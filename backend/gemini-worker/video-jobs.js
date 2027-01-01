const MAX_PROMPT_CHARS = 12_000;
const MAX_CONTINUITY_CHARS = 12_000;
const MAX_ID_CHARS = 120;
const ALLOWED_ASPECT_RATIOS = new Set(["16:9", "9:16", "1:1"]);
const TERMINAL_STATUSES = new Set(["completed", "failed", "cancelled"]);

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" }
  });
}

function validText(value, max) {
  return typeof value === "string" && value.trim().length > 0 && value.length <= max;
}

export function validateVideoJobInput(value) {
  if (!value || typeof value !== "object" || Array.isArray(value)) {
    throw Object.assign(new Error("El cuerpo de la tarea no es válido."), { status: 400 });
  }
  const projectId = typeof value.projectId === "string" ? value.projectId.trim() : "";
  const sceneId = typeof value.sceneId === "string" ? value.sceneId.trim() : "";
  const prompt = typeof value.prompt === "string" ? value.prompt.trim() : "";
  const continuity = typeof value.continuity === "string" ? value.continuity.trim() : "";
  const durationSeconds = value.durationSeconds === undefined ? 5 : value.durationSeconds;
  const aspectRatio = value.aspectRatio === undefined ? "16:9" : value.aspectRatio;

  if (!validText(projectId, MAX_ID_CHARS) || !validText(sceneId, MAX_ID_CHARS)) {
    throw Object.assign(new Error("Faltan projectId o sceneId válidos."), { status: 400 });
  }
  if (!validText(prompt, MAX_PROMPT_CHARS)) {
    throw Object.assign(new Error("El prompt debe contener texto y no superar 12,000 caracteres."), { status: 400 });
  }
  if (continuity && continuity.length > MAX_CONTINUITY_CHARS) {
    throw Object.assign(new Error("El contexto de continuidad supera 12,000 caracteres."), { status: 413 });
  }
  if (!Number.isInteger(durationSeconds) || durationSeconds < 1 || durationSeconds > 15) {
    throw Object.assign(new Error("La duración debe estar entre 1 y 15 segundos."), { status: 400 });
  }
  if (!ALLOWED_ASPECT_RATIOS.has(aspectRatio)) {
    throw Object.assign(new Error("La relación de aspecto no está permitida."), { status: 400 });
  }

  return { projectId, sceneId, prompt, continuity, durationSeconds, aspectRatio };
}

export function createVideoJobService({ store, provider, now = () => Date.now(), idFactory = () => crypto.randomUUID() }) {
  if (!store || typeof store.getByIdempotencyKey !== "function" ||
      typeof store.put !== "function" || typeof store.get !== "function" ||
      typeof store.update !== "function") {
    throw new TypeError("El almacenamiento de tareas no implementa el contrato requerido.");
  }
  if (!provider || typeof provider.submit !== "function") {
    throw Object.assign(new Error("El proveedor de vídeo no está configurado."), { status: 503 });
  }

  return {
    async create(rawInput, idempotencyKey) {
      if (!validText(idempotencyKey, 128) || idempotencyKey.length < 8) {
        throw Object.assign(new Error("Falta una clave de idempotencia válida."), { status: 400 });
      }
      const input = validateVideoJobInput(rawInput);
      const existing = await store.getByIdempotencyKey(idempotencyKey);
      if (existing) return existing;

      const id = idFactory();
      const timestamp = now();
      const reservation = {
        id,
        ...input,
        status: "submitting",
        provider: provider.name || "custom",
        providerJobId: null,
        createdAt: timestamp,
        updatedAt: timestamp,
        resultUrl: null,
        error: null
      };
      const reserved = await store.put(reservation, idempotencyKey);
      if (reserved.id !== id) return reserved;

      try {
        const submitted = await provider.submit({ ...input, idempotencyKey });
        if (!submitted || typeof submitted.providerJobId !== "string" || !submitted.providerJobId) {
          throw Object.assign(new Error("El proveedor devolvió una referencia de tarea no válida."), { status: 502 });
        }
        return store.update(id, {
          status: "queued",
          providerJobId: submitted.providerJobId,
          updatedAt: now()
        });
      } catch (error) {
        await store.update(id, {
          status: "failed",
          error: "No se pudo enviar la tarea al proveedor.",
          updatedAt: now()
        });
        throw error;
      }
    },

    async get(id) {
      if (!validText(id, MAX_ID_CHARS)) {
        throw Object.assign(new Error("Identificador de tarea no válido."), { status: 400 });
      }
      const record = await store.get(id);
      if (!record) throw Object.assign(new Error("No se encontró la tarea."), { status: 404 });
      return record;
    },

    async cancel(id) {
      const record = await this.get(id);
      if (TERMINAL_STATUSES.has(record.status)) return record;
      if (typeof provider.cancel === "function" && record.providerJobId) {
        await provider.cancel(record.providerJobId);
      }
      return store.update(id, { status: "cancelled", updatedAt: now() });
    }
  };
}

/**
 * Cloudflare Durable Object storage for video-job records.
 * The Worker can expose this class through a VIDEO_JOBS binding.
 */
export class VideoJobStore {
  constructor(state) {
    this.storage = state.storage;
  }

  async fetch(request) {
    const url = new URL(request.url);
    const parts = url.pathname.split("/").filter(Boolean);

    if (request.method === "GET" && parts.length === 2 && parts[0] === "jobs") {
      const record = await this.storage.get(`job:${parts[1]}`);
      return record ? json(record) : json({ error: "No se encontró la tarea." }, 404);
    }

    if (request.method === "GET" && parts.length === 3 && parts[0] === "jobs" && parts[1] === "idempotency") {
      const id = await this.storage.get(`idempotency:${parts[2]}`);
      if (!id) return json({ error: "No se encontró la tarea." }, 404);
      const record = await this.storage.get(`job:${id}`);
      return record ? json(record) : json({ error: "No se encontró la tarea." }, 404);
    }

    if (request.method === "POST" && url.pathname === "/jobs") {
      let payload;
      try { payload = await request.json(); } catch { return json({ error: "JSON inválido." }, 400); }
      if (!payload?.record?.id || !validText(payload.idempotencyKey, 128)) {
        return json({ error: "Registro o clave de idempotencia no válidos." }, 400);
      }
      const result = await this.storage.transaction(async txn => {
        const key = `idempotency:${payload.idempotencyKey}`;
        const existingId = await txn.get(key);
        if (existingId) return await txn.get(`job:${existingId}`);
        await txn.put(`job:${payload.record.id}`, payload.record);
        await txn.put(key, payload.record.id);
        return payload.record;
      });
      return json(result, 201);
    }

    if (request.method === "PATCH" && parts.length === 2 && parts[0] === "jobs") {
      let patch;
      try { patch = await request.json(); } catch { return json({ error: "JSON inválido." }, 400); }
      const record = await this.storage.get(`job:${parts[1]}`);
      if (!record) return json({ error: "No se encontró la tarea." }, 404);
      const updated = { ...record, ...patch, id: record.id, updatedAt: Date.now() };
      await this.storage.put(`job:${parts[1]}`, updated);
      return json(updated);
    }

    return json({ error: "Ruta no encontrada." }, 404);
  }
}

export function createDurableObjectJobStore(namespace) {
  if (!namespace || typeof namespace.idFromName !== "function" || typeof namespace.get !== "function") {
    throw new TypeError("Falta el binding VIDEO_JOBS de Durable Objects.");
  }
  const stub = namespace.get(namespace.idFromName("creador-ia-360-video-jobs"));
  const call = async (path, init) => {
    const response = await stub.fetch(`https://video-jobs.internal${path}`, init);
    const body = await response.json();
    if (!response.ok) throw Object.assign(new Error(body.error || "Error de almacenamiento de tareas."), { status: response.status });
    return body;
  };
  return {
    getByIdempotencyKey: async key => {
      try { return await call(`/jobs/idempotency/${encodeURIComponent(key)}`); }
      catch (error) { if (error.status === 404) return null; throw error; }
    },
    put: (record, idempotencyKey) => call("/jobs", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ record, idempotencyKey })
    }),
    get: id => call(`/jobs/${encodeURIComponent(id)}`),
    update: (id, patch) => call(`/jobs/${encodeURIComponent(id)}`, {
      method: "PATCH",
      headers: { "content-type": "application/json" },
      body: JSON.stringify(patch)
    })
  };
}

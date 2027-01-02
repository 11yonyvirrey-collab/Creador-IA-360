import { VideoJobStore, createDurableObjectJobStore, createVideoJobService } from "./video-jobs.js";

export { VideoJobStore };

const JSON_HEADERS = { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" };
const MAX_BODY_BYTES = 32_000;
const MAX_PROMPT_CHARS = 12_000;
const DEFAULT_MODEL = "gemini-3.8-flash";

function reply(data, status = 200) {
  return new Response(JSON.stringify(data), { status, headers: JSON_HEADERS });
}

function authorized(request, env) {
  return Boolean(env.APP_ACCESS_TOKEN) &&
    request.headers.get("authorization") === `Bearer ${env.APP_ACCESS_TOKEN}`;
}

async function readJson(request) {
  const type = request.headers.get("content-type") || "";
  if (!type.toLowerCase().includes("application/json")) {
    return { error: reply({ error: "El contenido debe enviarse como JSON." }, 415) };
  }
  const declaredLength = Number(request.headers.get("content-length") || 0);
  if (declaredLength > MAX_BODY_BYTES) {
    return { error: reply({ error: "La solicitud supera el tamaño permitido." }, 413) };
  }
  try {
    const raw = await request.text();
    if (new TextEncoder().encode(raw).byteLength > MAX_BODY_BYTES) {
      return { error: reply({ error: "La solicitud supera el tamaño permitido." }, 413) };
    }
    const value = JSON.parse(raw);
    if (!value || typeof value !== "object" || Array.isArray(value)) {
      return { error: reply({ error: "El cuerpo JSON debe ser un objeto." }, 400) };
    }
    return { value };
  } catch {
    return { error: reply({ error: "JSON inválido." }, 400) };
  }
}

/**
 * Video-job HTTP routes. Provider submission intentionally remains disabled
 * until a real provider is selected and configured; no paid API is called.
 */
export async function handleVideoJobRequest(request, env, dependencies = {}) {
  const url = new URL(request.url);
  if (!url.pathname.startsWith("/api/video/jobs")) return null;
  if (!env.APP_ACCESS_TOKEN) return reply({ error: "El backend no tiene configurado el token de acceso." }, 503);
  if (!authorized(request, env)) return reply({ error: "No autorizado." }, 401);
  if (!env.VIDEO_JOBS && !dependencies.store) {
    return reply({ error: "El almacenamiento de tareas no está configurado." }, 503);
  }

  const store = dependencies.store || createDurableObjectJobStore(env.VIDEO_JOBS);
  const provider = dependencies.provider || {
    name: "unconfigured",
    async submit() {
      throw Object.assign(new Error("El proveedor de generación de vídeo aún no está configurado."), { status: 503 });
    }
  };
  const service = createVideoJobService({ store, provider, now: dependencies.now, idFactory: dependencies.idFactory });
  const collectionPath = "/api/video/jobs";

  try {
    if (url.pathname === collectionPath && request.method === "POST") {
      if (!dependencies.provider) {
        return reply({ error: "La generación visual aún no está habilitada: falta configurar un proveedor." }, 503);
      }
      const parsed = await readJson(request);
      if (parsed.error) return parsed.error;
      const key = request.headers.get("idempotency-key") || "";
      const job = await service.create(parsed.value, key);
      return reply({ job }, 202);
    }

    const cancelMatch = url.pathname.match(/^\/api\/video\/jobs\/([^/]+)\/cancel$/);
    if (cancelMatch && request.method === "POST") {
      const job = await service.cancel(decodeURIComponent(cancelMatch[1]));
      return reply({ job });
    }

    const jobMatch = url.pathname.match(/^\/api\/video\/jobs\/([^/]+)$/);
    if (jobMatch && request.method === "GET") {
      const job = await service.get(decodeURIComponent(jobMatch[1]));
      return reply({ job });
    }
    return reply({ error: "Ruta o método no permitido." }, 404);
  } catch (error) {
    const status = Number.isInteger(error?.status) ? error.status : 500;
    return reply({ error: status >= 500 ? "No se pudo procesar la tarea de vídeo." : error.message }, status);
  }
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: {
        "access-control-allow-origin": "*",
        "access-control-allow-methods": "GET, POST, OPTIONS",
        "access-control-allow-headers": "content-type, authorization, idempotency-key",
        "access-control-max-age": "86400"
      }});
    }
    if (url.pathname.startsWith("/api/video/jobs")) {
      return await handleVideoJobRequest(request, env);
    }
    if (url.pathname === "/health" && request.method === "GET") {
      const geminiConfigured = Boolean(env.GEMINI_API_KEY);
      const openaiConfigured = Boolean(env.OPENAI_API_KEY && env.APP_ACCESS_TOKEN);
      return reply({
        ok: true,
        service: "creador-ia-360-gemini-proxy",
        configured: Boolean(env.APP_ACCESS_TOKEN && geminiConfigured),
        providers: {
          gemini: geminiConfigured,
          openai: openaiConfigured,
          video: false
        }
      });
    }
    if (url.pathname === "/api/openai" && request.method === "POST") {
      if (!env.APP_ACCESS_TOKEN) {
        return reply({ error: "El backend no tiene configurado APP_ACCESS_TOKEN." }, 503);
      }
      if (!authorized(request, env)) {
        return reply({ error: "No autorizado." }, 401);
      }
      if (!env.OPENAI_API_KEY) {
        return reply({ error: "OpenAI no está configurado en el servidor." }, 503);
      }
      const parsed = await readJson(request);
      if (parsed.error) return parsed.error;
      const prompt = typeof parsed.value.prompt === "string" ? parsed.value.prompt.trim() : "";
      if (!prompt) return reply({ error: "La solicitud está vacía." }, 400);
      if (prompt.length > MAX_PROMPT_CHARS) {
        return reply({ error: "La solicitud supera el límite permitido." }, 413);
      }
      const model = env.OPENAI_MODEL || "gpt-4o-mini";
      let upstream;
      try {
        upstream = await fetch("https://api.openai.com/v1/chat/completions", {
          method: "POST",
          headers: {
            "content-type": "application/json",
            authorization: `Bearer ${env.OPENAI_API_KEY}`
          },
          body: JSON.stringify({
            model,
            messages: [{ role: "user", content: prompt }],
            max_tokens: 1024,
            temperature: 0.7
          })
        });
      } catch {
        return reply({ error: "No se pudo conectar con el servicio de OpenAI." }, 502);
      }
      const raw = await upstream.text();
      let data;
      try { data = JSON.parse(raw); } catch { data = {}; }
      if (!upstream.ok) {
        const message = data?.error?.message || `OpenAI respondió HTTP ${upstream.status}.`;
        return reply({ error: String(message).slice(0, 500) }, upstream.status === 429 ? 429 : 502);
      }
      const text = data?.choices?.[0]?.message?.content?.trim();
      if (!text) return reply({ error: "OpenAI no devolvió texto." }, 502);
      return reply({ text, model: data.model || model });
    }

    if (url.pathname !== "/api/gemini" || request.method !== "POST") {
      return reply({ error: "Ruta no encontrada." }, 404);
    }
    if (!env.GEMINI_API_KEY || !env.APP_ACCESS_TOKEN) {
      return reply({ error: "El backend no tiene configurados sus secretos." }, 503);
    }
    if (!authorized(request, env)) {
      return reply({ error: "No autorizado." }, 401);
    }
    const parsed = await readJson(request);
    if (parsed.error) return parsed.error;
    const prompt = typeof parsed.value.prompt === "string" ? parsed.value.prompt.trim() : "";
    if (!prompt) return reply({ error: "La solicitud está vacía." }, 400);
    if (prompt.length > MAX_PROMPT_CHARS) {
      return reply({ error: "La solicitud supera el límite permitido." }, 413);
    }

    const model = env.GEMINI_MODEL || DEFAULT_MODEL;
    const configuredOutputLimit = Number(env.GEMINI_MAX_OUTPUT_TOKENS || 1024);
    const maxOutputTokens = Number.isFinite(configuredOutputLimit)
      ? Math.min(2048, Math.max(128, Math.floor(configuredOutputLimit)))
      : 1024;
    const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:generateContent`;
    let upstream;
    try {
      upstream = await fetch(endpoint, {
        method: "POST",
        headers: { "content-type": "application/json", "x-goog-api-key": env.GEMINI_API_KEY },
        body: JSON.stringify({
          contents: [{ role: "user", parts: [{ text: prompt }] }],
          generationConfig: { maxOutputTokens }
        })
      });
    } catch {
      return reply({ error: "No se pudo conectar con el servicio de Gemini." }, 502);
    }
    const raw = await upstream.text();
    let data;
    try { data = JSON.parse(raw); } catch { data = {}; }
    if (!upstream.ok) {
      const message = data?.error?.message || `Gemini respondió HTTP ${upstream.status}.`;
      return reply({ error: String(message).slice(0, 500) }, upstream.status === 429 ? 429 : 502);
    }
    const text = (data?.candidates?.[0]?.content?.parts || [])
      .map(part => typeof part.text === "string" ? part.text : "").join("\\n").trim();
    if (!text) return reply({ error: "Gemini no devolvió texto. Revisa límites o seguridad del modelo." }, 502);
    return reply({ text, model: data.modelVersion || model });
  }
};

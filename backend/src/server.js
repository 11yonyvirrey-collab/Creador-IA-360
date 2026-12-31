import http from "node:http";
import { timingSafeEqual } from "node:crypto";

const port = Number(process.env.PORT || 8080);
const accessToken = process.env.APP_ACCESS_TOKEN || "";
const geminiKey = process.env.GEMINI_API_KEY || "";
const geminiModel = process.env.GEMINI_MODEL || "gemini-2.5-flash";
const openaiKey = process.env.OPENAI_API_KEY || "";
const openaiModel = process.env.OPENAI_MODEL || "gpt-4o-mini";
const maxBodyBytes = 24_000;
const minRequestIntervalMs = 2_500;
const recentRequests = new Map();

function send(res, status, data) {
  res.writeHead(status, {
    "content-type": "application/json; charset=utf-8",
    "cache-control": "no-store",
    "x-content-type-options": "nosniff",
    "referrer-policy": "no-referrer"
  });
  res.end(JSON.stringify(data));
}

function tokenMatches(candidate) {
  if (!accessToken || !candidate) return false;
  const a = Buffer.from(accessToken);
  const b = Buffer.from(candidate);
  return a.length === b.length && timingSafeEqual(a, b);
}

function authorized(req) {
  const header = req.headers.authorization || "";
  const match = /^Bearer (.+)$/i.exec(header);
  return Boolean(match && tokenMatches(match[1]));
}

function rateAllowed(req) {
  const key = req.socket.remoteAddress || "unknown";
  const now = Date.now();
  const previous = recentRequests.get(key) || 0;
  if (now - previous < minRequestIntervalMs) return false;
  recentRequests.set(key, now);
  if (recentRequests.size > 5_000) {
    for (const [ip, timestamp] of recentRequests) {
      if (now - timestamp > 60_000) recentRequests.delete(ip);
    }
  }
  return true;
}

async function readJson(req) {
  let raw = "";
  for await (const chunk of req) {
    raw += chunk;
    if (Buffer.byteLength(raw) > maxBodyBytes) {
      const error = new Error("La consulta es demasiado grande.");
      error.status = 413;
      throw error;
    }
  }
  try {
    return JSON.parse(raw || "{}");
  } catch {
    const error = new Error("El cuerpo JSON no es válido.");
    error.status = 400;
    throw error;
  }
}

async function askGemini(prompt) {
  if (!geminiKey) throw Object.assign(new Error("Gemini no está configurado en el servidor."), { status: 503 });
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 55_000);
  try {
    const response = await fetch(
      `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(geminiModel)}:generateContent`,
      {
        method: "POST",
        headers: { "content-type": "application/json", "x-goog-api-key": geminiKey },
        body: JSON.stringify({ contents: [{ role: "user", parts: [{ text: prompt }] }] }),
        signal: controller.signal
      }
    );
    const payload = await response.json().catch(() => ({}));
    if (!response.ok) {
      const status = response.status === 429 ? 429 : 502;
      throw Object.assign(new Error(payload?.error?.message || "Gemini no pudo completar la consulta."), { status });
    }
    const text = (payload?.candidates?.[0]?.content?.parts || [])
      .map(part => part.text || "").join("\n").trim();
    if (!text) throw Object.assign(new Error("Gemini devolvió una respuesta vacía."), { status: 502 });
    return { text, model: geminiModel };
  } catch (error) {
    if (error?.name === "AbortError") {
      throw Object.assign(new Error("Gemini tardó demasiado en responder."), { status: 504 });
    }
    throw error;
  } finally {
    clearTimeout(timeout);
  }
}

async function askOpenAI(prompt) {
  if (!openaiKey) throw Object.assign(new Error("OpenAI no está configurado en el servidor."), { status: 503 });
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 55_000);
  try {
    const response = await fetch("https://api.openai.com/v1/chat/completions", {
      method: "POST",
      headers: {
        "content-type": "application/json",
        authorization: `Bearer ${openaiKey}`
      },
      body: JSON.stringify({
        model: openaiModel,
        messages: [{ role: "user", content: prompt }],
        temperature: 0.7
      }),
      signal: controller.signal
    });
    const payload = await response.json().catch(() => ({}));
    if (!response.ok) {
      const status = response.status === 429 ? 429 : 502;
      throw Object.assign(new Error(payload?.error?.message || "OpenAI no pudo completar la consulta."), { status });
    }
    const text = payload?.choices?.[0]?.message?.content?.trim();
    if (!text) throw Object.assign(new Error("OpenAI devolvió una respuesta vacía."), { status: 502 });
    return { text, model: openaiModel };
  } catch (error) {
    if (error?.name === "AbortError") {
      throw Object.assign(new Error("OpenAI tardó demasiado en responder."), { status: 504 });
    }
    throw error;
  } finally {
    clearTimeout(timeout);
  }
}

const server = http.createServer(async (req, res) => {
  if (req.method === "GET" && req.url === "/health") {
    // Keep an unconfigured server diagnosable, but protect configuration status once a token exists.
    if (accessToken && !authorized(req)) {
      return send(res, 401, { error: "No autorizado. Revisa el token de acceso." });
    }
    return send(res, 200, {
      ok: true,
      service: "creador-ia-360",
      configured: Boolean(accessToken && (geminiKey || openaiKey)),
      providers: { gemini: Boolean(geminiKey), openai: Boolean(openaiKey) }
    });
  }

  const provider = req.url === "/api/gemini" ? "gemini"
    : req.url === "/api/openai" ? "openai" : "";
  if (req.method !== "POST" || !provider) {
    return send(res, 404, { error: "Ruta no encontrada." });
  }
  if (!accessToken) {
    return send(res, 503, { error: "El administrador aún no configuró APP_ACCESS_TOKEN." });
  }
  if (!authorized(req)) {
    return send(res, 401, { error: "No autorizado. Revisa el token de acceso." });
  }
  if (!req.headers["content-type"]?.toLowerCase().includes("application/json")) {
    return send(res, 415, { error: "Envía la consulta como application/json." });
  }
  if (!rateAllowed(req)) {
    return send(res, 429, { error: "Espera unos segundos antes de enviar otra consulta." });
  }

  try {
    const input = await readJson(req);
    const prompt = typeof input.prompt === "string" ? input.prompt.trim() : "";
    if (!prompt) return send(res, 400, { error: "Falta el campo prompt." });
    if (prompt.length > 12_000) return send(res, 413, { error: "La consulta supera el límite de 12,000 caracteres." });
    const result = provider === "gemini" ? await askGemini(prompt) : await askOpenAI(prompt);
    return send(res, 200, result);
  } catch (error) {
    const status = Number.isInteger(error?.status) ? error.status : 400;
    return send(res, status, { error: error?.message || "No se pudo procesar la solicitud." });
  }
});

server.requestTimeout = 60_000;
server.headersTimeout = 65_000;
server.keepAliveTimeout = 5_000;
server.listen(port, "0.0.0.0", () => {
  console.log(`Creador IA 360 backend escuchando en el puerto ${port}`);
});

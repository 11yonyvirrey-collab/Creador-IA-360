const JSON_HEADERS = { "content-type": "application/json; charset=utf-8", "cache-control": "no-store", "x-content-type-options": "nosniff" };
const MAX_BODY_BYTES = 32_000;
const MAX_PROMPT_CHARS = 12_000;
const DEFAULT_GEMINI_MODEL = "gemini-3.8-flash";
const DEFAULT_OPENAI_MODEL = "gpt-4o-mini";

function reply(data, status = 200) {
  return new Response(JSON.stringify(data), { status, headers: JSON_HEADERS });
}

async function readPrompt(request) {
  const contentType = request.headers.get("content-type") || "";
  if (!contentType.toLowerCase().includes("application/json")) {
    return { error: reply({ error: "El contenido debe enviarse como JSON." }, 415) };
  }
  const declaredLength = Number(request.headers.get("content-length") || 0);
  if (declaredLength > MAX_BODY_BYTES) {
    return { error: reply({ error: "La solicitud supera el tamaño permitido." }, 413) };
  }
  let payload;
  try {
    const rawBody = await request.text();
    if (new TextEncoder().encode(rawBody).byteLength > MAX_BODY_BYTES) {
      return { error: reply({ error: "La solicitud supera el tamaño permitido." }, 413) };
    }
    payload = JSON.parse(rawBody);
  } catch {
    return { error: reply({ error: "JSON inválido." }, 400) };
  }
  if (!payload || typeof payload !== "object" || Array.isArray(payload)) {
    return { error: reply({ error: "El cuerpo JSON debe ser un objeto." }, 400) };
  }
  const prompt = typeof payload.prompt === "string" ? payload.prompt.trim() : "";
  if (!prompt) return { error: reply({ error: "La solicitud está vacía." }, 400) };
  if (prompt.length > MAX_PROMPT_CHARS) {
    return { error: reply({ error: "La solicitud supera el límite permitido." }, 413) };
  }
  return { prompt };
}

async function askGemini(prompt, env) {
  if (!env.GEMINI_API_KEY) return reply({ error: "Gemini no está configurado en el servidor." }, 503);
  const model = env.GEMINI_MODEL || DEFAULT_GEMINI_MODEL;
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
    .map(part => typeof part.text === "string" ? part.text : "").join("\n").trim();
  if (!text) return reply({ error: "Gemini no devolvió texto. Revisa límites o seguridad del modelo." }, 502);
  return reply({ text, model: data.modelVersion || model });
}

async function askOpenAI(prompt, env) {
  if (!env.OPENAI_API_KEY) return reply({ error: "OpenAI no está configurado en el servidor." }, 503);
  const model = env.OPENAI_MODEL || DEFAULT_OPENAI_MODEL;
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

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: {
        "access-control-allow-origin": "*",
        "access-control-allow-methods": "GET, POST, OPTIONS",
        "access-control-allow-headers": "content-type, authorization",
        "access-control-max-age": "86400"
      }});
    }

    if (url.pathname === "/health" && request.method === "GET") {
      const geminiConfigured = Boolean(env.GEMINI_API_KEY && env.APP_ACCESS_TOKEN);
      const openaiConfigured = Boolean(env.OPENAI_API_KEY && env.APP_ACCESS_TOKEN);
      return reply({
        ok: true,
        service: "creador-ia-360-gemini-proxy",
        configured: geminiConfigured,
        providers: { gemini: geminiConfigured, openai: openaiConfigured }
      });
    }

    const provider = url.pathname === "/api/gemini" ? "gemini"
      : url.pathname === "/api/openai" ? "openai" : "";
    if (!provider || request.method !== "POST") {
      return reply({ error: "Ruta no encontrada." }, 404);
    }
    if (!env.APP_ACCESS_TOKEN) {
      return reply({ error: "El backend no tiene configurado APP_ACCESS_TOKEN." }, 503);
    }
    const auth = request.headers.get("authorization") || "";
    if (auth !== `Bearer ${env.APP_ACCESS_TOKEN}`) {
      return reply({ error: "No autorizado." }, 401);
    }

    const parsed = await readPrompt(request);
    if (parsed.error) return parsed.error;
    return provider === "gemini"
      ? askGemini(parsed.prompt, env)
      : askOpenAI(parsed.prompt, env);
  }
};

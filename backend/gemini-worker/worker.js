const JSON_HEADERS = { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" };
const MAX_BODY_BYTES = 32_000;
const MAX_PROMPT_CHARS = 12_000;
const DEFAULT_MODEL = "gemini-3.8-flash";
const DEFAULT_IMAGE_MODEL = "gemini-nano-banana-3";

function reply(data, status = 200) {
  return new Response(JSON.stringify(data), { status, headers: JSON_HEADERS });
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
      return reply({
        ok: true,
        service: "creador-ia-360-gemini-proxy",
        configured: Boolean(env.APP_ACCESS_TOKEN && (env.GEMINI_API_KEY || env.OPENAI_API_KEY)),
        providers: {
          gemini: Boolean(env.GEMINI_API_KEY),
          openai: Boolean(env.OPENAI_API_KEY)
        }
      });
    }
    if (!["/api/gemini", "/api/openai", "/api/image"].includes(url.pathname) || request.method !== "POST") {
      return reply({ error: "Ruta no encontrada." }, 404);
    }
    const isOpenAI = url.pathname === "/api/openai";
    const isImage = url.pathname === "/api/image";
    if (!env.APP_ACCESS_TOKEN || (isOpenAI ? !env.OPENAI_API_KEY : !env.GEMINI_API_KEY)) {
      return reply({ error: isOpenAI
        ? "Falta configurar OPENAI_API_KEY y APP_ACCESS_TOKEN en el Worker."
        : "Falta configurar GEMINI_API_KEY y APP_ACCESS_TOKEN en el Worker." }, 503);
    }
    const auth = request.headers.get("authorization") || "";
    if (auth !== `Bearer ${env.APP_ACCESS_TOKEN}`) {
      return reply({ error: "No autorizado." }, 401);
    }
    const contentType = request.headers.get("content-type") || "";
    if (!contentType.toLowerCase().includes("application/json")) {
      return reply({ error: "El contenido debe enviarse como JSON." }, 415);
    }
    const declaredLength = Number(request.headers.get("content-length") || 0);
    if (declaredLength > MAX_BODY_BYTES) {
      return reply({ error: "La solicitud supera el tamaño permitido." }, 413);
    }
    let payload;
    try {
      const rawBody = await request.text();
      if (new TextEncoder().encode(rawBody).byteLength > MAX_BODY_BYTES) {
        return reply({ error: "La solicitud supera el tamaño permitido." }, 413);
      }
      payload = JSON.parse(rawBody);
    } catch {
      return reply({ error: "JSON inválido." }, 400);
    }
    const prompt = typeof payload.prompt === "string" ? payload.prompt.trim() : "";
    if (!prompt) return reply({ error: "La solicitud está vacía." }, 400);
    if (prompt.length > MAX_PROMPT_CHARS) {
      return reply({ error: "La solicitud supera el límite permitido." }, 413);
    }

    if (isImage) {
      const model = env.GEMINI_IMAGE_MODEL || DEFAULT_IMAGE_MODEL;
      let upstream;
      try {
        upstream = await fetch("https://generativelanguage.googleapis.com/v1beta/interactions", {
          method: "POST",
          headers: {
            "content-type": "application/json",
            "x-goog-api-key": env.GEMINI_API_KEY,
            "Api-Revision": "2026-05-20"
          },
          body: JSON.stringify({
            model,
            input: prompt,
            response_format: {
              type: "image",
              mime_type: "image/png",
              image_size: "1K",
              aspect_ratio: ["1:1", "16:9", "9:16"].includes(payload.aspectRatio) ? payload.aspectRatio : "1:1"
            }
          })
        });
      } catch {
        return reply({ error: "No se pudo conectar con el generador de imágenes Gemini." }, 502);
      }
      const raw = await upstream.text();
      let data;
      try { data = JSON.parse(raw); } catch { data = {}; }
      if (!upstream.ok) {
        const message = data?.error?.message || data?.message || `Gemini Image respondió HTTP ${upstream.status}.`;
        return reply({ error: String(message).slice(0, 500) }, upstream.status === 429 ? 429 : 502);
      }
      const image = data?.output_image;
      if (!image?.data) return reply({ error: "Gemini no devolvió datos de imagen." }, 502);
      return reply({ imageBase64: image.data, mimeType: image.mime_type || "image/png", model: data.model || model });
    }

    if (isOpenAI) {
      const model = env.OPENAI_MODEL || "gpt-6-luna";
      const configuredOutputLimit = Number(env.OPENAI_MAX_OUTPUT_TOKENS || 1024);
      const maxOutputTokens = Number.isFinite(configuredOutputLimit)
        ? Math.min(2048, Math.max(128, Math.floor(configuredOutputLimit)))
        : 1024;
      let upstream;
      try {
        upstream = await fetch("https://api.openai.com/v1/responses", {
          method: "POST",
          headers: {
            "content-type": "application/json",
            authorization: `Bearer ${env.OPENAI_API_KEY}`
          },
          body: JSON.stringify({ model, input: prompt, max_output_tokens: maxOutputTokens })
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
      const text = (data?.output || [])
        .flatMap(item => item?.content || [])
        .filter(item => item?.type === "output_text" && typeof item.text === "string")
        .map(item => item.text)
        .join("\n").trim();
      if (!text) return reply({ error: "OpenAI no devolvió texto en la respuesta." }, 502);
      return reply({ text, model: data.model || model });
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
      .map(part => typeof part.text === "string" ? part.text : "").join("\n").trim();
    if (!text) return reply({ error: "Gemini no devolvió texto. Revisa límites o seguridad del modelo." }, 502);
    return reply({ text, model: data.modelVersion || model });
  }
};

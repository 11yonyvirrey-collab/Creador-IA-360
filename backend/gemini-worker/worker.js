const JSON_HEADERS = { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" };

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
        "access-control-allow-headers": "content-type, authorization"
      }});
    }
    if (url.pathname === "/health" && request.method === "GET") {
      return reply({ ok: true, service: "creador-ia-360-gemini-proxy" });
    }
    if (url.pathname !== "/api/gemini" || request.method !== "POST") {
      return reply({ error: "Ruta no encontrada." }, 404);
    }
    if (!env.GEMINI_API_KEY || !env.APP_ACCESS_TOKEN) {
      return reply({ error: "El backend no tiene configurados sus secretos." }, 503);
    }
    const auth = request.headers.get("authorization") || "";
    if (auth !== `Bearer ${env.APP_ACCESS_TOKEN}`) {
      return reply({ error: "No autorizado." }, 401);
    }
    let payload;
    try { payload = await request.json(); }
    catch { return reply({ error: "JSON inválido." }, 400); }
    const prompt = typeof payload.prompt === "string" ? payload.prompt.trim() : "";
    if (!prompt) return reply({ error: "La solicitud está vacía." }, 400);
    if (prompt.length > 12000) return reply({ error: "La solicitud supera el límite permitido." }, 413);

    const model = env.GEMINI_MODEL || "gemini-2.0-flash";
    const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:generateContent`;
    let upstream;
    try {
      upstream = await fetch(endpoint, {
        method: "POST",
        headers: { "content-type": "application/json", "x-goog-api-key": env.GEMINI_API_KEY },
        body: JSON.stringify({ contents: [{ role: "user", parts: [{ text: prompt }] }] })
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
    return reply({ text, model });
  }
};

import test from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";

const source = await readFile(new URL("../worker.js", import.meta.url), "utf8");
const { default: worker } = await import(
  `data:text/javascript;base64,${Buffer.from(source).toString("base64")}`
);

function request(path, { method = "GET", headers = {}, body } = {}) {
  return new Request(`https://worker.test${path}`, { method, headers, body });
}

test("health conserva los campos que espera la app y no expone secretos", async () => {
  const response = await worker.fetch(request("/health"), {
    GEMINI_API_KEY: "test-gemini-secret",
    APP_ACCESS_TOKEN: "test-app-token"
  });
  assert.equal(response.status, 200);
  const data = await response.json();
  assert.equal(data.ok, true);
  assert.equal(data.service, "creador-ia-360-gemini-proxy");
  assert.equal(data.configured, true);
  assert.equal(data.providers.gemini, true);
  assert.equal(data.providers.openai, false);
  assert.equal(JSON.stringify(data).includes("test-gemini-secret"), false);
});

test("Gemini sigue respondiendo con el contrato { text }", async () => {
  const originalFetch = globalThis.fetch;
  let upstreamRequest;
  globalThis.fetch = async (url, init) => {
    upstreamRequest = { url: String(url), init };
    return new Response(JSON.stringify({
      modelVersion: "test-gemini-model",
      candidates: [{ content: { parts: [{ text: "Respuesta Gemini de prueba" }] } }]
    }), { status: 200, headers: { "content-type": "application/json" } });
  };
  try {
    const response = await worker.fetch(request("/api/gemini", {
      method: "POST",
      headers: { authorization: "Bearer app-token", "content-type": "application/json" },
      body: JSON.stringify({ prompt: "Prueba" })
    }), { GEMINI_API_KEY: "gemini-secret", APP_ACCESS_TOKEN: "app-token" });
    assert.equal(response.status, 200);
    const data = await response.json();
    assert.equal(data.text, "Respuesta Gemini de prueba");
    assert.match(upstreamRequest.url, /generativelanguage\.googleapis\.com/);
    assert.equal(upstreamRequest.init.headers["x-goog-api-key"], "gemini-secret");
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("OpenAI funciona solo con secreto configurado y conserva { text }", async () => {
  const originalFetch = globalThis.fetch;
  let upstreamRequest;
  globalThis.fetch = async (url, init) => {
    upstreamRequest = { url: String(url), init };
    return new Response(JSON.stringify({
      model: "test-openai-model",
      choices: [{ message: { content: "Respuesta OpenAI de prueba" } }]
    }), { status: 200, headers: { "content-type": "application/json" } });
  };
  try {
    const response = await worker.fetch(request("/api/openai", {
      method: "POST",
      headers: { authorization: "Bearer app-token", "content-type": "application/json" },
      body: JSON.stringify({ prompt: "Prueba" })
    }), { OPENAI_API_KEY: "openai-secret", APP_ACCESS_TOKEN: "app-token" });
    assert.equal(response.status, 200);
    assert.equal((await response.json()).text, "Respuesta OpenAI de prueba");
    assert.equal(upstreamRequest.url, "https://api.openai.com/v1/chat/completions");
    assert.equal(upstreamRequest.init.headers.authorization, "Bearer openai-secret");
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("rechaza solicitudes sin token válido", async () => {
  const response = await worker.fetch(request("/api/openai", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ prompt: "Prueba" })
  }), { OPENAI_API_KEY: "openai-secret", APP_ACCESS_TOKEN: "app-token" });
  assert.equal(response.status, 401);
});

test("rechaza cuerpo JSON inválido y contenido no JSON", async () => {
  const env = { GEMINI_API_KEY: "gemini-secret", APP_ACCESS_TOKEN: "app-token" };
  const invalidType = await worker.fetch(request("/api/gemini", {
    method: "POST",
    headers: { authorization: "Bearer app-token", "content-type": "text/plain" },
    body: "hola"
  }), env);
  assert.equal(invalidType.status, 415);

  const invalidJson = await worker.fetch(request("/api/gemini", {
    method: "POST",
    headers: { authorization: "Bearer app-token", "content-type": "application/json" },
    body: "{"
  }), env);
  assert.equal(invalidJson.status, 400);

  const nullJson = await worker.fetch(request("/api/gemini", {
    method: "POST",
    headers: { authorization: "Bearer app-token", "content-type": "application/json" },
    body: "null"
  }), env);
  assert.equal(nullJson.status, 400);
  assert.deepEqual(await nullJson.json(), { error: "El cuerpo JSON debe ser un objeto." });
});

test("OpenAI devuelve 503 sin clave y no intenta llamar al proveedor", async () => {
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async () => { throw new Error("No debe ejecutarse"); };
  try {
    const response = await worker.fetch(request("/api/openai", {
      method: "POST",
      headers: { authorization: "Bearer app-token", "content-type": "application/json" },
      body: JSON.stringify({ prompt: "Prueba" })
    }), { APP_ACCESS_TOKEN: "app-token" });
    assert.equal(response.status, 503);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

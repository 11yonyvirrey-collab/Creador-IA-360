import test from "node:test";
import assert from "node:assert/strict";
import worker from "../worker.js";

function request(path, { method = "GET", headers = {}, body } = {}) {
  return new Request(`https://worker.test${path}`, { method, headers, body });
}

const authHeaders = {
  authorization: "Bearer app-token",
  "content-type": "application/json"
};

test("health preserves Gemini compatibility and reports optional OpenAI without secrets", async () => {
  const response = await worker.fetch(request("/health"), {
    GEMINI_API_KEY: "gemini-test-secret",
    APP_ACCESS_TOKEN: "app-token"
  });
  assert.equal(response.status, 200);
  const data = await response.json();
  assert.equal(data.ok, true);
  assert.equal(data.service, "creador-ia-360-gemini-proxy");
  assert.equal(data.configured, true);
  assert.equal(data.providers.gemini, true);
  assert.equal(data.providers.openai, false);
  assert.equal(JSON.stringify(data).includes("gemini-test-secret"), false);
});

test("OpenAI route uses configured secret and preserves the { text, model } contract", async () => {
  const originalFetch = globalThis.fetch;
  let captured;
  globalThis.fetch = async (url, init) => {
    captured = { url: String(url), init };
    return new Response(JSON.stringify({
      model: "test-openai-model",
      choices: [{ message: { content: "Respuesta OpenAI de prueba" } }]
    }), { status: 200, headers: { "content-type": "application/json" } });
  };
  try {
    const response = await worker.fetch(request("/api/openai", {
      method: "POST",
      headers: authHeaders,
      body: JSON.stringify({ prompt: "Prueba" })
    }), { APP_ACCESS_TOKEN: "app-token", OPENAI_API_KEY: "openai-test-secret" });
    assert.equal(response.status, 200);
    const data = await response.json();
    assert.equal(data.text, "Respuesta OpenAI de prueba");
    assert.equal(data.model, "test-openai-model");
    assert.equal(captured.url, "https://api.openai.com/v1/chat/completions");
    assert.equal(captured.init.headers.authorization, "Bearer openai-test-secret");
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Gemini route remains available and keeps its response contract", async () => {
  const originalFetch = globalThis.fetch;
  let calledUrl = "";
  globalThis.fetch = async url => {
    calledUrl = String(url);
    return new Response(JSON.stringify({
      modelVersion: "test-gemini-model",
      candidates: [{ content: { parts: [{ text: "Respuesta Gemini de prueba" }] } }]
    }), { status: 200, headers: { "content-type": "application/json" } });
  };
  try {
    const response = await worker.fetch(request("/api/gemini", {
      method: "POST",
      headers: authHeaders,
      body: JSON.stringify({ prompt: "Prueba" })
    }), { APP_ACCESS_TOKEN: "app-token", GEMINI_API_KEY: "gemini-test-secret" });
    assert.equal(response.status, 200);
    const data = await response.json();
    assert.equal(data.text, "Respuesta Gemini de prueba");
    assert.match(calledUrl, /generativelanguage\\.googleapis\\.com/);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("OpenAI rejects unauthorized requests and does not call the provider", async () => {
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async () => { throw new Error("Provider must not be called"); };
  try {
    const response = await worker.fetch(request("/api/openai", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ prompt: "Prueba" })
    }), { APP_ACCESS_TOKEN: "app-token", OPENAI_API_KEY: "openai-test-secret" });
    assert.equal(response.status, 401);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("OpenAI returns 503 and makes no provider call when its key is absent", async () => {
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async () => { throw new Error("Provider must not be called"); };
  try {
    const response = await worker.fetch(request("/api/openai", {
      method: "POST",
      headers: authHeaders,
      body: JSON.stringify({ prompt: "Prueba" })
    }), { APP_ACCESS_TOKEN: "app-token" });
    assert.equal(response.status, 503);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("rejects null JSON instead of throwing", async () => {
  const response = await worker.fetch(request("/api/gemini", {
    method: "POST",
    headers: authHeaders,
    body: "null"
  }), { APP_ACCESS_TOKEN: "app-token", GEMINI_API_KEY: "gemini-test-secret" });
  assert.equal(response.status, 400);
  assert.deepEqual(await response.json(), { error: "El cuerpo JSON debe ser un objeto." });
});

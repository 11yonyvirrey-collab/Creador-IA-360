import test from "node:test";
import assert from "node:assert/strict";
import worker from "../gemini-worker/worker.js";

async function health(env) {
  const response = await worker.fetch(
    new Request("https://worker.example/health"),
    env
  );
  return { response, body: await response.json() };
}

test("Worker health matches Android provider contract when Gemini is configured", async () => {
  const { response, body } = await health({
    APP_ACCESS_TOKEN: "test-token",
    GEMINI_API_KEY: "test-gemini-key"
  });

  assert.equal(response.status, 200);
  assert.equal(body.ok, true);
  assert.equal(body.configured, true);
  assert.deepEqual(body.providers, { gemini: true, openai: false, video: false });
});

test("Worker health reports providers unavailable when secrets are missing", async () => {
  const { response, body } = await health({});

  assert.equal(response.status, 200);
  assert.equal(body.ok, true);
  assert.equal(body.configured, false);
  assert.deepEqual(body.providers, { gemini: false, openai: false, video: false });
});

test("Worker health does not report configured when access token is missing", async () => {
  const { response, body } = await health({ GEMINI_API_KEY: "test-gemini-key" });

  assert.equal(response.status, 200);
  assert.equal(body.configured, false);
  assert.deepEqual(body.providers, { gemini: true, openai: false, video: false });
});

test("Worker rejects unauthorized generation without contacting Gemini", async () => {
  const originalFetch = globalThis.fetch;
  let upstreamCalled = false;
  globalThis.fetch = async () => {
    upstreamCalled = true;
    throw new Error("Unexpected provider call");
  };

  try {
    const response = await worker.fetch(new Request("https://worker.example/api/gemini", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ prompt: "test" })
    }), {
      APP_ACCESS_TOKEN: "test-token",
      GEMINI_API_KEY: "test-gemini-key"
    });

    assert.equal(response.status, 401);
    assert.equal(upstreamCalled, false);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

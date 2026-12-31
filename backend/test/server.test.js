import test from "node:test";
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import net from "node:net";
import { once } from "node:events";
import { fileURLToPath } from "node:url";

const backendDir = fileURLToPath(new URL("..", import.meta.url));

async function unusedPort() {
  const server = net.createServer();
  server.listen(0, "127.0.0.1");
  await once(server, "listening");
  const { port } = server.address();
  await new Promise((resolve, reject) => server.close(error => error ? reject(error) : resolve()));
  return port;
}

async function startBackend(t, { token = "test-access-token" } = {}) {
  const port = await unusedPort();
  const child = spawn(process.execPath, ["src/server.js"], {
    cwd: backendDir,
    env: {
      ...process.env,
      PORT: String(port),
      APP_ACCESS_TOKEN: token,
      GEMINI_API_KEY: "",
      OPENAI_API_KEY: ""
    },
    stdio: ["ignore", "ignore", "pipe"]
  });

  let stderr = "";
  child.stderr.setEncoding("utf8");
  child.stderr.on("data", chunk => { stderr += chunk; });

  const baseUrl = `http://127.0.0.1:${port}`;
  let ready = false;
  for (let attempt = 0; attempt < 60; attempt += 1) {
    if (child.exitCode !== null) break;
    try {
      const response = await fetch(`${baseUrl}/health`, {
        headers: token ? { authorization: `Bearer ${token}` } : {}
      });
      if (response.status === 200) {
        ready = true;
        break;
      }
    } catch {
      // The child process may still be starting.
    }
    await new Promise(resolve => setTimeout(resolve, 100));
  }

  if (!ready) {
    child.kill("SIGTERM");
    throw new Error(`Backend did not become ready. ${stderr}`);
  }

  t.after(async () => {
    if (child.exitCode === null) {
      child.kill("SIGTERM");
      await Promise.race([
        once(child, "exit"),
        new Promise(resolve => setTimeout(resolve, 2_000))
      ]);
    }
  });

  return { baseUrl, token };
}

function auth(token) {
  return { authorization: `Bearer ${token}` };
}

test("health reports providers as unconfigured and requires a token", async t => {
  const { baseUrl, token } = await startBackend(t);
  assert.equal((await fetch(`${baseUrl}/health`)).status, 401);
  assert.equal((await fetch(`${baseUrl}/health`, { headers: auth("wrong-token") })).status, 401);

  const response = await fetch(`${baseUrl}/health`, { headers: auth(token) });
  assert.equal(response.status, 200);
  const body = await response.json();
  assert.equal(body.ok, true);
  assert.equal(body.configured, false);
  assert.deepEqual(body.providers, { gemini: false, openai: false });
});

test("AI routes reject missing or incorrect access tokens", async t => {
  const { baseUrl, token } = await startBackend(t);
  const url = `${baseUrl}/api/gemini`;
  const payload = JSON.stringify({ prompt: "test without provider calls" });

  assert.equal((await fetch(url, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: payload
  })).status, 401);

  assert.equal((await fetch(url, {
    method: "POST",
    headers: { ...auth("wrong-token"), "content-type": "application/json" },
    body: payload
  })).status, 401);

  assert.equal((await fetch(url, {
    method: "POST",
    headers: { ...auth(token), "content-type": "application/json" },
    body: payload
  })).status, 503);
});

test("health remains available without an application access token", async t => {
  const { baseUrl } = await startBackend(t, { token: "" });
  const response = await fetch(`${baseUrl}/health`);
  assert.equal(response.status, 200);
  const body = await response.json();
  assert.equal(body.ok, true);
  assert.equal(body.configured, false);
  assert.deepEqual(body.providers, { gemini: false, openai: false });
});

test("AI routes fail closed when the application access token is not configured", async t => {
  const { baseUrl } = await startBackend(t, { token: "" });
  const response = await fetch(`${baseUrl}/api/gemini`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ prompt: "This must not call any provider." })
  });
  assert.equal(response.status, 503);
});

test("AI routes require application/json", async t => {
  const { baseUrl, token } = await startBackend(t);
  const response = await fetch(`${baseUrl}/api/gemini`, {
    method: "POST",
    headers: { ...auth(token), "content-type": "text/plain" },
    body: "prompt"
  });
  assert.equal(response.status, 415);
});

test("invalid JSON is rejected", async t => {
  const { baseUrl, token } = await startBackend(t);
  const response = await fetch(`${baseUrl}/api/gemini`, {
    method: "POST",
    headers: { ...auth(token), "content-type": "application/json" },
    body: "{"
  });
  assert.equal(response.status, 400);
  assert.match((await response.json()).error, /JSON/);
});

test("missing prompt is rejected", async t => {
  const { baseUrl, token } = await startBackend(t);
  const response = await fetch(`${baseUrl}/api/gemini`, {
    method: "POST",
    headers: { ...auth(token), "content-type": "application/json" },
    body: JSON.stringify({ other: "value" })
  });
  assert.equal(response.status, 400);
  assert.match((await response.json()).error, /prompt/);
});

test("prompts above 12,000 characters are rejected", async t => {
  const { baseUrl, token } = await startBackend(t);
  const response = await fetch(`${baseUrl}/api/gemini`, {
    method: "POST",
    headers: { ...auth(token), "content-type": "application/json" },
    body: JSON.stringify({ prompt: "x".repeat(12_001) })
  });
  assert.equal(response.status, 413);
});

test("request bodies above the byte limit are rejected", async t => {
  const { baseUrl, token } = await startBackend(t);
  const response = await fetch(`${baseUrl}/api/gemini`, {
    method: "POST",
    headers: { ...auth(token), "content-type": "application/json" },
    body: "x".repeat(24_001)
  });
  assert.equal(response.status, 413);
});

test("OpenAI route stays unavailable when its key is absent", async t => {
  const { baseUrl, token } = await startBackend(t);
  const response = await fetch(`${baseUrl}/api/openai`, {
    method: "POST",
    headers: { ...auth(token), "content-type": "application/json" },
    body: JSON.stringify({ prompt: "This must not call OpenAI." })
  });
  assert.equal(response.status, 503);
  assert.match((await response.json()).error, /OpenAI no está configurado/);
});

test("unknown routes return 404", async t => {
  const { baseUrl } = await startBackend(t);
  assert.equal((await fetch(`${baseUrl}/not-a-route`)).status, 404);
});

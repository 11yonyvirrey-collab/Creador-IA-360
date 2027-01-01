import test from "node:test";
import assert from "node:assert/strict";
import { handleVideoJobRequest } from "../gemini-worker/worker.js";

function memoryStore() {
  const jobs = new Map();
  const keys = new Map();
  return {
    async getByIdempotencyKey(key) {
      const id = keys.get(key);
      return id ? jobs.get(id) || null : null;
    },
    async put(record, key) {
      const existing = await this.getByIdempotencyKey(key);
      if (existing) return existing;
      jobs.set(record.id, record);
      keys.set(key, record.id);
      return record;
    },
    async get(id) { return jobs.get(id) || null; },
    async update(id, patch) {
      const current = jobs.get(id);
      if (!current) throw Object.assign(new Error("No encontrado"), { status: 404 });
      const updated = { ...current, ...patch };
      jobs.set(id, updated);
      return updated;
    }
  };
}

const env = { APP_ACCESS_TOKEN: "test-token" };
const auth = { authorization: "Bearer test-token" };
const input = {
  projectId: "project-1",
  sceneId: "scene-1",
  prompt: "Escena de prueba sin generación real",
  continuity: "El vestuario permanece igual.",
  durationSeconds: 5,
  aspectRatio: "16:9"
};

function request(path, method = "GET", body, headers = auth) {
  return new Request(`https://worker.test${path}`, {
    method,
    headers: body === undefined ? headers : { ...headers, "content-type": "application/json" },
    body: body === undefined ? undefined : JSON.stringify(body)
  });
}

test("video routes reject missing and invalid bearer tokens", async () => {
  const store = memoryStore();
  const missing = await handleVideoJobRequest(request("/api/video/jobs", "GET", undefined, {}), env, { store });
  const invalid = await handleVideoJobRequest(request("/api/video/jobs/job-1", "GET", undefined, { authorization: "Bearer wrong" }), env, { store });
  assert.equal(missing.status, 401);
  assert.equal(invalid.status, 401);
});

test("video create route stays disabled without an explicitly injected provider", async () => {
  const response = await handleVideoJobRequest(request("/api/video/jobs", "POST", input), env, { store: memoryStore() });
  assert.equal(response.status, 503);
  assert.match((await response.json()).error, /proveedor/);
});

test("authenticated video routes create, read and cancel a job using the fake provider", async () => {
  const store = memoryStore();
  const provider = {
    name: "route-test-provider",
    async submit() { return { providerJobId: "provider-job-1" }; },
    async cancel(id) { assert.equal(id, "provider-job-1"); }
  };
  const dependencies = { store, provider, idFactory: () => "job-route-1" };
  const create = await handleVideoJobRequest(
    request("/api/video/jobs", "POST", input, { ...auth, "idempotency-key": "route-key-0001" }),
    env,
    dependencies
  );
  assert.equal(create.status, 202);
  const created = (await create.json()).job;
  assert.equal(created.status, "queued");

  const read = await handleVideoJobRequest(request("/api/video/jobs/job-route-1", "GET"), env, dependencies);
  assert.equal(read.status, 200);
  assert.equal((await read.json()).job.id, "job-route-1");

  const cancel = await handleVideoJobRequest(request("/api/video/jobs/job-route-1/cancel", "POST", {}), env, dependencies);
  assert.equal(cancel.status, 200);
  assert.equal((await cancel.json()).job.status, "cancelled");
});

test("video create route validates idempotency and malformed JSON", async () => {
  const store = memoryStore();
  const provider = { async submit() { return { providerJobId: "provider-job" }; } };
  const dependencies = { store, provider, idFactory: () => "job-invalid" };
  const missingKey = await handleVideoJobRequest(
    request("/api/video/jobs", "POST", input),
    env,
    dependencies
  );
  assert.equal(missingKey.status, 400);

  const malformed = new Request("https://worker.test/api/video/jobs", {
    method: "POST",
    headers: { ...auth, "content-type": "application/json", "idempotency-key": "route-key-0002" },
    body: "{bad"
  });
  const badJson = await handleVideoJobRequest(malformed, env, dependencies);
  assert.equal(badJson.status, 400);
});

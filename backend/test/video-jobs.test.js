import test from "node:test";
import assert from "node:assert/strict";
import {
  createVideoJobService,
  validateVideoJobInput,
  VideoJobStore
} from "../gemini-worker/video-jobs.js";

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
      if (!current) throw Object.assign(new Error("not found"), { status: 404 });
      const updated = { ...current, ...patch };
      jobs.set(id, updated);
      return updated;
    }
  };
}

const validInput = {
  projectId: "project-1",
  sceneId: "scene-1",
  prompt: "Una escena cinematográfica de prueba",
  continuity: "El personaje conserva su vestuario azul.",
  durationSeconds: 6,
  aspectRatio: "16:9"
};

test("video job input validates required fields and bounded generation settings", () => {
  assert.deepEqual(validateVideoJobInput(validInput), validInput);
  assert.throws(() => validateVideoJobInput({ ...validInput, durationSeconds: 30 }), /duración/);
  assert.throws(() => validateVideoJobInput({ ...validInput, aspectRatio: "4:3" }), /aspecto/);
  assert.throws(() => validateVideoJobInput({ ...validInput, prompt: "" }), /prompt/);
});

test("video job service submits once and returns the existing job for an idempotency key", async () => {
  const store = memoryStore();
  let submissions = 0;
  const provider = {
    name: "fake-test-provider",
    async submit(input) {
      submissions++;
      assert.equal(input.prompt, validInput.prompt);
      return { providerJobId: "fake-job-1" };
    }
  };
  const service = createVideoJobService({
    store,
    provider,
    now: () => 1_800_000_000_000,
    idFactory: () => "job-1"
  });

  const first = await service.create(validInput, "request-key-0001");
  const second = await service.create(validInput, "request-key-0001");

  assert.equal(first.id, "job-1");
  assert.equal(first.status, "queued");
  assert.equal(first.provider, "fake-test-provider");
  assert.deepEqual(second, first);
  assert.equal(submissions, 1);
});

test("video job service can read and cancel a queued job through the provider contract", async () => {
  const store = memoryStore();
  let cancelledProviderId = null;
  const provider = {
    async submit() { return { providerJobId: "fake-job-2" }; },
    async cancel(id) { cancelledProviderId = id; }
  };
  const service = createVideoJobService({
    store, provider, now: () => 1_800_000_000_100, idFactory: () => "job-2"
  });

  await service.create(validInput, "request-key-0002");
  const found = await service.get("job-2");
  const cancelled = await service.cancel("job-2");

  assert.equal(found.status, "queued");
  assert.equal(cancelled.status, "cancelled");
  assert.equal(cancelledProviderId, "fake-job-2");
});

test("video job service rejects invalid idempotency keys and missing providers", async () => {
  const store = memoryStore();
  const service = createVideoJobService({ store, provider: { async submit() { return { providerJobId: "x" }; } } });
  await assert.rejects(() => service.create(validInput, "short"), /idempotencia/);
  assert.throws(() => createVideoJobService({ store, provider: null }), /no está configurado/);
});

class MemoryStorage {
  constructor() { this.values = new Map(); }
  async get(key) { return this.values.get(key); }
  async put(key, value) { this.values.set(key, value); }
  async transaction(callback) { return callback(this); }
}

test("Durable Object storage persists jobs and enforces idempotency", async () => {
  const storage = new MemoryStorage();
  const durableObject = new VideoJobStore({ storage });
  const record = { id: "persisted-1", status: "queued" };
  const request = () => new Request("https://video-jobs.internal/jobs", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ record, idempotencyKey: "persist-key-0001" })
  });

  const first = await durableObject.fetch(request());
  const second = await durableObject.fetch(request());
  const read = await durableObject.fetch(new Request("https://video-jobs.internal/jobs/persisted-1"));

  assert.equal(first.status, 201);
  assert.equal(second.status, 201);
  assert.deepEqual(await read.json(), record);
});

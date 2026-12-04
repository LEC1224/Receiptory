const assert = require("node:assert/strict");
const { once } = require("node:events");
const { mkdtempSync, rmSync } = require("node:fs");
const { tmpdir } = require("node:os");
const { join } = require("node:path");
const { test } = require("node:test");

test("legacy photo requests preserve their schema and only completed extractions use a credit", async t => {
  const dir = mkdtempSync(join(tmpdir(), "receiptory-legacy-test-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  process.env.ENTITLEMENTS_FILE = join(dir, "test-credits.json");
  process.env.OPENAI_API_KEY = "test-only";
  delete process.env.OPENAI_MODEL;
  const { buildOpenAiRequest, server } = require("./server");
  const payload = { user_id: "synthetic", image_base64: "test-photo", categories: [{ id: "food", name: "Food" }] };
  const override = buildOpenAiRequest(payload, "gpt-4.1-mini");
  assert.equal(override.model, "gpt-4.1-mini");
  assert.equal(override.reasoning, undefined);
  const receipt = { merchant: "Market", date: "", total: 4, raw_text: "Milk 4.00",
    items: [{ name: "Milk", cost: 4 }], category_decision: { action: "use_existing", existing_category_id: "food", new_category_name: "" } };
  const outputs = [
    { status: "incomplete", output: [] },
    { status: "completed", output: [{ type: "message", content: [{ type: "refusal", refusal: "Unreadable" }] }] },
    { status: "completed", output: [{ type: "message", content: [{ type: "output_text", text: "{}" }] }] },
    { status: "completed", output: [{ type: "message", content: [{ type: "output_text", text: JSON.stringify(receipt) }] }] },
  ];
  const request = global.fetch;
  t.mock.method(global, "fetch", async (url, init) => {
    assert.equal(url, "https://api.openai.com/v1/responses");
    const body = JSON.parse(init.body);
    assert.equal(body.model, "gpt-6-luna");
    assert.equal(body.reasoning.effort, "none");
    assert.equal(body.store, false);
    assert.equal(body.input[0].content[1].image_url, "data:image/jpeg;base64,test-photo");
    assert.deepEqual(body.text.format.schema.required.sort(), Object.keys(receipt).sort());
    assert.ok(init.signal instanceof AbortSignal);
    return Response.json(outputs.shift());
  });
  server.listen(0, "127.0.0.1");
  await once(server, "listening");
  t.after(() => { server.closeAllConnections(); server.close(); });
  const post = (route, data) => request("http://127.0.0.1:" + server.address().port + route, {
    method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify(data),
  });
  for (let i = 0; i < 3; i++) assert.equal((await post("/extract", payload)).status, 502);
  const usage = async () => (await (await post("/entitlements", { user_id: "synthetic" })).json()).used_scans;
  assert.equal(await usage(), 0);
  const good = await post("/extract", payload);
  assert.equal(good.status, 200);
  assert.deepEqual(await good.json(), receipt);
  assert.equal(await usage(), 1);
  assert.equal(outputs.length, 0);
});

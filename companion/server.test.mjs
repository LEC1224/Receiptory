import assert from 'node:assert/strict';
import { once } from 'node:events';
import http from 'node:http';
import { test } from 'node:test';
import { handler } from './server.mjs';

const token = 'a-test-token-longer-than-24-characters';
const rows = ['Sample Market', '2026-01-15', 'Milk 4.00', 'Total 4.00'];
const selection = { merchant: 1, date: 2, total: 4, items: [3] };

async function fixture(t, select, timeout) {
  const server = http.createServer(handler(token, select, timeout)).listen(0, '127.0.0.1');
  await once(server, 'listening');
  t.after(() => { server.closeAllConnections(); server.close(); });
  const url = 'http://127.0.0.1:' + server.address().port + '/scan';
  return (data, auth = token, signal) => fetch(url, { method: 'POST', signal,
    headers: { authorization: 'Bearer ' + auth, 'content-type': 'application/json' },
    body: JSON.stringify(data) });
}

test('rejects unauthorized and malformed requests before invoking the account', async t => {
  let calls = 0;
  const post = await fixture(t, async data => { calls++; assert.deepEqual(data, rows); return selection; });
  assert.equal((await post({ rows }, 'wrong')).status, 401);
  assert.equal((await post({ rows, model: 'some-other-model' })).status, 400);
  assert.equal((await post({ rows: ['bad\nrow'] })).status, 400);
  assert.equal((await post({ rows: Array(97).fill('a') })).status, 400);
  const ok = await post({ rows });
  assert.equal(ok.status, 200);
  assert.deepEqual(await ok.json(), selection);
  assert.equal(calls, 1);
});

test('one in-flight scan, cancellation releases the slot', async t => {
  let announce, stopped;
  const began = new Promise(resolve => { announce = resolve; });
  const canceled = new Promise(resolve => { stopped = resolve; });
  const post = await fixture(t, (_data, signal) => new Promise((_resolve, reject) => {
    announce();
    signal.addEventListener('abort', () => { stopped(); reject(new Error('Canceled')); }, { once: true });
  }));
  const controller = new AbortController();
  const first = post({ rows }, token, controller.signal);
  await began;
  assert.equal((await post({ rows })).status, 429);
  controller.abort();
  await assert.rejects(first);
  await canceled;
});

test('bounds provider time and excludes unverified output', async t => {
  const slow = await fixture(t, (_rows, signal) => new Promise((_res, reject) =>
    signal.addEventListener('abort', () => reject(new Error('Timed out')), { once: true })), 100);
  assert.equal((await slow({ rows })).status, 504);
  const bad = await fixture(t, async () => ({ ...selection, total: 400 }));
  assert.equal((await bad({ rows })).status, 502);
  const duplicate = await fixture(t, async () => ({ ...selection, items: [selection.total] }));
  assert.equal((await duplicate({ rows })).status, 502);
});

import test, { after, before } from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { get } from 'node:http';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { keysFrom, newCode, newId } from '../site/js/crypt.js';

// Runs the real server on this computer, with its own empty storage.
const PORT = 8790, SITE = `http://localhost:${PORT}`, folder = mkdtempSync(`${tmpdir()}/harpy-server-`);
let running;

before(async () => {
  running = spawn('npx', ['wrangler', 'dev', '--port', PORT, '--persist-to', folder], { stdio: 'ignore', detached: true });
  for (let i = 0; i < 120; i++) {
    if (await fetch(`${SITE}/api/hello`).then(r => r.ok, () => false)) return;
    await new Promise(done => setTimeout(done, 250));
  }
  throw new Error('The server did not start');
});
after(() => { process.kill(-running.pid); rmSync(folder, { recursive: true, force: true }); });

async function device(code = newCode()) {
  const keys = await keysFrom(code);
  const ask = async (op, body = {}, extra = {}) => {
    const reply = await fetch(`${SITE}/api/${keys.business}/${op}`, { method: 'POST', body: JSON.stringify(body), ...extra, headers: { Authorization: `Bearer ${extra.token ?? keys.token}`, ...extra.headers } });
    return { status: reply.status, parts: reply.headers.get('X-Parts'), ...(reply.headers.get('Content-Type') === 'application/json' ? await reply.json() : { bytes: new Uint8Array(await reply.arrayBuffer()) }) };
  };
  return { code, keys, ask };
}

test('keeps changes in order and hands them on', async () => {
  const { ask } = await device(), [a, b] = [newId(), newId()];
  assert.deepEqual((await ask('start')).seq, 0);
  assert.equal((await ask('push', { since: 0, changes: [{ id: a, x: 'one' }, { id: b, x: 'two' }] })).seq, 2);
  assert.equal((await ask('push', { since: 2, changes: [{ id: a, x: null }] })).seq, 3);
  const all = await ask('pull', { since: 0 });
  assert.deepEqual([all.seq, all.more, all.recs], [3, false, [{ id: b, x: 'two' }, { id: a, x: null }]]);
  assert.deepEqual((await ask('pull', { since: 2 })).recs, [{ id: a, x: null }]);
  await ask('close');
});

test('takes nothing from a device that is behind', async () => {
  const { ask } = await device(), id = newId();
  await ask('start');
  await ask('push', { since: 0, changes: [{ id, x: 'first' }] });
  const late = await ask('push', { since: 0, changes: [{ id, x: 'second' }] });
  assert.deepEqual([late.status, late.error], [409, 'behind']);
  assert.equal((await ask('pull', { since: 0 })).recs[0].x, 'first');
  await ask('close');
});

test('hands on a big business in pages', async () => {
  const { ask } = await device(), changes = Array.from({ length: 7001 }, (_, i) => ({ id: newId(), x: `record ${i} ${'x'.repeat(500)}` }));
  await ask('start');
  assert.equal((await ask('push', { since: 0, changes })).seq, 7001);
  const got = [];
  for (let since = 0, more = true; more;) { const page = await ask('pull', { since }); got.push(...page.recs); ({ seq: since, more } = page); }
  assert.deepEqual(got, changes);
  await ask('close');
});

test('turns away the wrong code, other websites and nonsense', async () => {
  const { ask } = await device();
  assert.equal((await ask('pull', { since: 0 })).status, 404);
  await ask('start');
  for (const op of ['start', 'pull', 'push', 'files', 'close']) assert.deepEqual((await ask(op, {}, { token: 'f'.repeat(64) })).error, 'code');
  assert.equal((await ask('pull', {}, { token: 'short' })).status, 403);
  assert.equal((await ask('pull', { since: 0 }, { headers: { Origin: 'https://elsewhere.example' } })).status, 403);
  assert.equal((await ask('push', { since: 0, changes: [{ id: 'x', x: 'y' }] })).status, 400);
  assert.equal((await ask('pull', {}, { body: '{' })).status, 400);
  assert.equal((await fetch(`${SITE}/api/door/letIn`, { method: 'POST' })).status, 404);
  await ask('close');
});

test('a mistyped address opens the website', async () => {
  const visit = (path, mode) => new Promise(done => get(`${SITE}/${path}`, { headers: { 'Sec-Fetch-Mode': mode } }, reply => { reply.resume(); done(reply); }));
  const { statusCode, headers } = await visit('bookings', 'navigate');
  assert.deepEqual([statusCode, headers.location], [302, `${SITE}/`]);
  assert.equal((await visit('js/missing.js', 'cors')).statusCode, 404);
  assert.equal((await visit('', 'navigate')).statusCode, 200);
});

test('keeps files in parts, and only lists whole ones', async () => {
  const { ask } = await device(), id = newId(), bytes = crypto.getRandomValues(new Uint8Array(60_000));
  const put = part => ask(`file/${id}/${part}?of=2`, {}, { method: 'PUT', body: bytes.subarray(part * 30_000, (part + 1) * 30_000) });
  await ask('start');
  await put(0);
  assert.deepEqual((await ask('files')).files, []);
  await put(1);
  const { files } = await ask('files');
  assert.deepEqual(files.map(f => [f.id, f.bytes]), [[id, 60_000]]);
  const second = await ask(`file/${id}/1`, {}, { method: 'GET', body: undefined });
  assert.equal(second.parts, '2');
  assert.deepEqual(second.bytes, bytes.subarray(30_000));
  await ask('forgetFiles', { ids: [id] });
  assert.equal((await ask(`file/${id}/0`, {}, { method: 'GET', body: undefined })).status, 404);
  await ask('close');
});

test('lets in only as many businesses as it is meant for, and closing one makes room', async () => {
  const inside = await Promise.all([device(), device(), device()]);
  for (const { ask } of inside) {
    assert.equal((await ask('start')).status, 200);
    await ask('push', { since: 0, changes: [{ id: newId(), x: 'x' }] });
  }
  const another = await device();
  assert.equal((await another.ask('start')).error, 'full');
  await inside[1].ask('close');
  assert.equal((await inside[1].ask('pull', { since: 0 })).status, 404);
  assert.equal((await another.ask('start')).status, 200);
  assert.equal((await inside[0].ask('pull', { since: 0 })).recs.length, 1);
  for (const { ask } of [inside[0], inside[2], another]) await ask('close');
});

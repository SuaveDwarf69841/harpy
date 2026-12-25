import test, { beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { newCode, newId } from '../site/js/crypt.js';
import { Store } from '../site/js/store.js';
import { Sync } from '../site/js/sync.js';

// Two browsers and web/server/worker.js, all in memory.

// These are separate browsers, not tabs of one.
delete globalThis.BroadcastChannel;

const later = work => { const request = {}; queueMicrotask(() => { request.result = work(); request.onsuccess?.({ target: request }); }); return request; };
/** As much of IndexedDB as store.js uses. */
function database() {
  const stores = {};
  const objectStore = name => {
    const rows = stores[name];
    return {
      get: key => later(() => structuredClone(rows.get(key))), getAll: () => later(() => [...rows.values()].map(v => structuredClone(v))), getAllKeys: () => later(() => [...rows.keys()]),
      put: (value, key) => { rows.set(key, structuredClone(value)); }, delete: key => { rows.delete(key); }, clear: () => { rows.clear(); },
      openCursor() {
        const keys = [...rows.keys()], request = {};
        const next = () => queueMicrotask(() => { const key = keys.shift(); request.onsuccess({ target: { result: key === undefined ? null : { value: rows.get(key), update: v => rows.set(key, v), continue: next } } }); });
        next();
        return request;
      },
    };
  };
  const idb = { createObjectStore: name => { stores[name] = new Map(); }, transaction: () => { const at = { objectStore }; setTimeout(() => at.oncomplete?.()); return at; } };
  return { open: () => { const request = { result: idb }; queueMicrotask(() => { request.onupgradeneeded(); request.onsuccess(); }); return request; } };
}

let businesses;
beforeEach(() => {
  businesses = new Map();
  globalThis.fetch = async (address, { method, body }) => {
    const [, , business, op, id, part] = address.split('?')[0].split('/'), given = typeof body === 'string' ? JSON.parse(body) : body;
    if (op === 'start' && !businesses.has(business)) businesses.set(business, { seq: 0, recs: new Map(), files: new Map() });
    const here = businesses.get(business);
    if (!here) return Response.json({ error: 'unknown' }, { status: 404 });
    switch (`${method} ${op}`) {
      case 'POST start': return Response.json({ seq: here.seq });
      case 'POST pull': return Response.json({ seq: here.seq, more: false, recs: [...here.recs].filter(([, r]) => r.seq > given.since).map(([id, { x }]) => ({ id, x })) });
      case 'POST push':
        if (given.since !== here.seq) return Response.json({ error: 'behind' }, { status: 409 });
        for (const { id, x } of given.changes) here.recs.set(id, { seq: ++here.seq, x });
        return Response.json({ seq: here.seq });
      case 'PUT file': here.files.set(`${id}/${part}`, given); return Response.json({});
      case 'POST close': businesses.delete(business); return Response.json({});
    }
  };
});

async function browser() {
  globalThis.indexedDB = database();
  const store = new Store();
  await store.open();
  return { store, sync: new Sync(store) };
}
const fill = store => store.change(step => {
  step.put('settings', { id: 1, businessName: 'Willow Harp' });
  const clientId = step.put('clients', { name: 'Mia Hart' }), id = step.put('invoices', { clientId, number: 'INV-0001', kind: 'INVOICE', status: 'SENT' });
  step.put('invoice_lines', { invoiceId: id, description: 'Playing', unitCents: 50_000 });
  step.put('km_rates', { year: 2027, centsPerKm: 90 });
});
const words = store => [...store.records().values()].map(({ t, r }) => `${t} ${r.businessName ?? r.name ?? r.number ?? r.description ?? r.centsPerKm ?? ''}`).sort();
async function connected() {
  const one = await browser(), two = await browser();
  await fill(one.store);
  await one.sync.start(newCode());
  await two.sync.start(one.sync.code, { join: true });
  return [one, two];
}

test('another browser gets everything', async () => {
  const [one, two] = await connected();
  assert.deepEqual(words(two.store), words(one.store));
  assert.deepEqual([one.sync.state, two.sync.state], ['ok', 'ok']);
});

test('after stopping everywhere, a new code sends everything again', async () => {
  const [one] = await connected(), before = words(one.store);
  await one.store.keepFile('receipts/receipt-1.jpg', new Blob(['photo']), true);
  await one.sync.close();
  await one.store.remember({ code: null, seq: 0, syncedAt: 0 });
  assert.equal(businesses.size, 0);
  await one.store.change(step => step.put('settings', { id: 1, phone: '0400 000 000' }));
  await one.sync.start(newCode());
  assert.equal(one.sync.state, 'ok');
  assert.deepEqual(words(one.store), before);

  const other = await browser();
  // It already has its own settings, which have to turn out to be the same ones.
  await other.store.change(step => step.put('settings', { id: 1, address: '1 Example Street' }));
  await other.sync.start(one.sync.code, { join: true });
  await one.sync.now();
  for (const { store } of [one, other]) {
    assert.deepEqual(words(store), before);
    const { businessName, phone, address } = store.one('settings');
    assert.deepEqual([businessName, phone, address], ['Willow Harp', '0400 000 000', '1 Example Street']);
  }
  assert.equal([...businesses.values()][0].files.size, 1);
  // What this browser has kept is the same as what it shows.
  const shown = words(one.store);
  await one.store.load();
  assert.deepEqual(words(one.store), shown);
  assert.deepEqual(one.store.unsent(), []);
});

test('a browser can leave once another device has removed the online copy', async () => {
  const [one, two] = await connected();
  await one.sync.close();
  await two.sync.now();
  assert.equal(two.sync.problem.kind, 'unknown');
  await two.sync.close();
  assert.equal(two.sync.state, 'off');
  assert.equal(two.store.all('clients').length, 1);
});

test('a server that lost everything gets it back', async () => {
  const [one, two] = await connected(), before = words(one.store);
  const [business] = businesses.values();
  business.recs.clear();
  business.seq = 0;
  await two.sync.now();
  await one.sync.now();
  assert.equal([...business.recs.values()].filter(r => r.x).length, before.length);
  assert.deepEqual(words(one.store), before);
  assert.deepEqual(words(two.store), before);
});

test('a booking whose client has not come yet waits out of sight', async () => {
  const [one, two] = await connected(), clientId = newId();
  // Straight into the first browser's records, as no screen would do it.
  await one.store.change(step => { step.put('clients', { id: clientId, name: 'Late' }); step.put('bookings', { clientId, title: 'Early' }); });
  const [business] = businesses.values();
  await one.sync.now();
  const kept = business.recs.get(clientId);
  business.recs.delete(clientId);
  await two.sync.now();
  assert.equal(two.store.all('bookings').length, 0);
  await two.store.change(step => step.put('clients', { name: 'Someone else' }));
  await two.sync.now();
  assert.equal(two.sync.state, 'ok');
  business.recs.set(clientId, { ...kept, seq: ++business.seq });
  await two.sync.now();
  assert.equal(two.store.all('bookings')[0].clientId, clientId);
});

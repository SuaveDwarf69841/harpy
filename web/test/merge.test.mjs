import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { catchUp, merge, same } from '../site/js/merge.js';
import { STARTS } from '../site/js/store.js';

const { cases } = JSON.parse(readFileSync(new URL('merge-cases.json', import.meta.url)));
const records = given => new Map(Object.entries(given).map(([id, record]) => [id, record && { t: record[0], r: record[1] }]));

for (const { name, base, local, incoming, target, unplaced = [] } of cases) {
  test(name, () => {
    const got = merge(records(base), records(local), records(incoming), STARTS);
    const wanted = records(target);
    assert.deepEqual([...got.target.keys()].sort(), [...wanted.keys()].sort());
    for (const [id, record] of wanted) assert.ok(same(got.target.get(id), record), `${id}: ${JSON.stringify(got.target.get(id))}`);
    assert.deepEqual([...got.unplaced], unplaced);
  });
}

test('once both have synced, both hold the same', () => {
  for (const { base, local, incoming } of cases) {
    // This device merges and sends. The other one then takes whatever was sent.
    const [b, l, i] = [base, local, incoming].map(records);
    const { target } = merge(b, l, i, STARTS);
    const server = new Map(b);
    for (const [id, record] of i) if (record) server.set(id, record); else server.delete(id);
    const sent = new Map();
    for (const [id, record] of target) if (!server.has(id) || !same(server.get(id), record)) sent.set(id, record);
    for (const id of server.keys()) if (!target.has(id)) sent.set(id, null);
    const other = merge(server, new Map(server), sent, STARTS).target;
    assert.deepEqual([...other.keys()].sort(), [...target.keys()].sort());
    for (const [id, record] of target) assert.ok(same(other.get(id), record));
  }
});

test('a form left open keeps what was filled in and takes the rest from the record', () => {
  const opened = { booking: { date: 5, notes: '', dressCode: '', studentId: null }, lines: [1, 2], newClient: null };
  const draft = { booking: { date: 5, notes: 'Bring the small harp', dressCode: '', studentId: null }, lines: [1, 2], newClient: null };
  const now = { booking: { date: 9, notes: 'From the phone', dressCode: 'Black', studentId: 'isla' }, lines: [1, 2, 3], newClient: null };
  assert.deepEqual(catchUp(opened, draft, now), { booking: { date: 9, notes: 'Bring the small harp', dressCode: 'Black', studentId: 'isla' }, lines: [1, 2, 3], newClient: null });
  assert.deepEqual(catchUp(opened, { ...draft, lines: [2], newClient: { name: 'Mia' } }, now).lines, [2]);
  assert.deepEqual(catchUp(opened, { ...draft, newClient: { name: 'Mia' } }, now).newClient, { name: 'Mia' });
});

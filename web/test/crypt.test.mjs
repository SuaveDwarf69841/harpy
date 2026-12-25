import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { keysFrom, newCode, readCode, showCode } from '../site/js/crypt.js';

const vectors = JSON.parse(readFileSync(new URL('vectors.json', import.meta.url)));

test('makes the same keys as the phone', async () => {
  const keys = await keysFrom(vectors.code);
  assert.equal(keys.business, vectors.business);
  assert.equal(keys.token, vectors.token);
  assert.equal(await keys.idFor('km_rates|2027'), vectors.idForKmRates2027);
  assert.deepEqual(await keys.openRecord(vectors.record.id, vectors.record.sealed), vectors.record.opened);
  const part = await keys.openPart(vectors.file.id, 0, 1, Buffer.from(vectors.file.sealed, 'base64'));
  assert.equal(Buffer.from(part).toString(), vectors.file.opened);
});

test('a record only opens under its own id and with its own code', async () => {
  const keys = await keysFrom(vectors.code), sealed = await keys.sealRecord('a', { t: 'songs', r: { title: 'Für Elise' } });
  assert.deepEqual(await keys.openRecord('a', sealed), { t: 'songs', r: { title: 'Für Elise' } });
  await assert.rejects(keys.openRecord('b', sealed));
  await assert.rejects((await keysFrom(newCode())).openRecord('a', sealed));
});

test('reads a code however it is typed', () => {
  const code = newCode();
  assert.equal(readCode(showCode(code)), code);
  assert.equal(readCode(` ${showCode(code).toLowerCase().replaceAll('-', ' ')} `), code);
  assert.equal(readCode(`https://harpy.example.workers.dev/#join/${code}`), code);
  assert.equal(readCode('ABCD'), null);
  assert.equal(readCode(code.slice(1) + '0'), null);
});

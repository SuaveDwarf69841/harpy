import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { ICONS } from '../site/lib/icons.js';

/* A link to a screen that isn't there, or an icon without a picture, shows no error until someone sees it. */

const read = path => readFileSync(new URL(`../site/js/${path}`, import.meta.url), 'utf8');
const source = readdirSync(new URL('../site/js/', import.meta.url), { recursive: true }).filter(f => f.endsWith('.js')).map(f => [f, read(f)]);
const screens = [...read('routes.js').split('export const ROUTES = {')[1].matchAll(/(?:'([^']+)'|(\w[\w-]*)): \w+/g)].map(m => (m[1] ?? m[2]).split('/'));
/** Something worked out, such as an id, fits any ":id". */
const fits = parts => screens.some(s => s.length === parts.length && s.every((part, i) => part === parts[i] || (part.startsWith(':') && parts[i])));

test('every link goes to a screen', () => {
  let found = 0;
  for (const [file, text] of source) for (const [, link] of text.matchAll(/(?:#\/|\b(?:go|back)[=(]\$?\{?["'`])((?:\$\{(?:[^{}]|\{[^{}]*\})*\}|[\w/-])+)/g)) {
    const parts = link.replace(/\$\{(?:[^{}]|\{[^{}]*\})*\}/g, '$').split('/');
    // Where all of it is worked out, there is nothing to look up. A link for joining is read before any screen is.
    if (parts[0].startsWith('$') || parts[0] === 'join') continue;
    found++;
    assert.ok(fits(parts), `${file} links to ${link}`);
  }
  assert.ok(found > 60, `${found} links found`);
});

test('every icon has a picture', () => {
  let found = 0;
  for (const [file, text] of source) for (const [, name] of text.matchAll(/\b(?:icon|Icon name)(?:=|: )["'](\w+)["']/g)) { found++; assert.ok(ICONS[name], `${file} uses ${name}`); }
  assert.ok(found > 40, `${found} icons found`);
});

/*
 * The sync code and what is made from it. The code never leaves the devices: the server only gets
 * an account number and a password that are worked out from it, and can't be turned back into it.
 * feature/sync/SyncKeys.kt does the same on the phone, and both are tested with test/vectors.json.
 */

/** No 0, O, 1 or I, because they are easily mixed up. 24 of these are 120 random bits. */
const LETTERS = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
export const CODE_LENGTH = 24;

const text = new TextEncoder();
const hex = bytes => [...bytes].map(b => b.toString(16).padStart(2, '0')).join('');
const random = length => crypto.getRandomValues(new Uint8Array(length));

export const newCode = () => [...random(CODE_LENGTH)].map(b => LETTERS[b & 31]).join('');
export const showCode = code => code.match(/.{1,4}/g).join('-');

/** Reads a code however it was typed, or a whole link with one in it. Null if it isn't one. */
export function readCode(typed) {
  const last = typed.includes('#') ? typed.slice(typed.lastIndexOf('#') + 1).replace(/^\/?join\//, '') : typed;
  const code = last.toUpperCase().replace(/[^A-Z0-9]/g, '');
  return code.length === CODE_LENGTH && [...code].every(c => LETTERS.includes(c)) ? code : null;
}

let lastId = 0;
/** A name for a new record that no other device will ever choose. It starts with the time, so records made later sort later. */
export function newId() {
  lastId = Math.max(lastId + 1, Date.now() * 16);
  return lastId.toString(16).padStart(13, '0') + hex(random(10)).slice(1);
}
export const newUuid = () => crypto.randomUUID();

const toBase64 = bytes => {
  let s = '';
  for (let i = 0; i < bytes.length; i += 32768) s += String.fromCharCode(...bytes.subarray(i, i + 32768));
  return btoa(s);
};
const fromBase64 = s => Uint8Array.from(atob(s), c => c.charCodeAt(0));

export async function keysFrom(code) {
  const base = await crypto.subtle.importKey('raw', text.encode(code), 'HKDF', false, ['deriveBits']);
  const part = async (name, length) => new Uint8Array(await crypto.subtle.deriveBits({ name: 'HKDF', hash: 'SHA-256', salt: text.encode('harpy-sync-1'), info: text.encode(name) }, base, length * 8));
  const aes = async name => crypto.subtle.importKey('raw', await part(name, 32), 'AES-GCM', false, ['encrypt', 'decrypt']);
  const names = await crypto.subtle.importKey('raw', await part('names', 32), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
  const records = await aes('records'), files = await aes('files');

  const seal = async (key, about, data) => {
    const iv = random(12);
    const sealed = new Uint8Array(await crypto.subtle.encrypt({ name: 'AES-GCM', iv, additionalData: text.encode(about) }, key, data));
    const all = new Uint8Array(12 + sealed.length);
    all.set(iv);
    all.set(sealed, 12);
    return all;
  };
  const open = async (key, about, all) => new Uint8Array(await crypto.subtle.decrypt({ name: 'AES-GCM', iv: all.subarray(0, 12), additionalData: text.encode(about) }, key, all.subarray(12)));

  return {
    business: hex(await part('business', 16)),
    token: hex(await part('token', 32)),
    /** The id for something that every device has to name the same way, such as a tax year or a file. */
    async idFor(name) { return hex(new Uint8Array(await crypto.subtle.sign('HMAC', names, text.encode(name))).subarray(0, 16)); },
    async sealRecord(id, record) { return toBase64(await seal(records, `record|${id}`, text.encode(JSON.stringify(record)))); },
    async openRecord(id, sealed) { return JSON.parse(new TextDecoder().decode(await open(records, `record|${id}`, fromBase64(sealed)))); },
    sealPart: (id, part, of, data) => seal(files, `file|${id}|${part}|${of}`, data),
    openPart: (id, part, of, data) => open(files, `file|${id}|${part}|${of}`, data),
  };
}

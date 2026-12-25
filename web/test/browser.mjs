import { Store } from '../site/js/store.js';

/* The website's records in memory, for tests. */

// Each one that is opened is a browser of its own, not another tab.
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

export async function openStore() {
  globalThis.indexedDB = database();
  const store = new Store();
  await store.open();
  return store;
}

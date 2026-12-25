/*
 * Lets the website open without the internet. The newest files are always used when they can be
 * fetched, and each one is kept for when they can't. Records never pass through here: they are in the
 * browser's own database, and talking to the sync server is left alone.
 */
const KEPT = 'harpy-files';
/** Long enough for a slow connection, and short enough not to look stuck on one that has dropped out. */
const PATIENCE = 4000;

self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', e => e.waitUntil(self.clients.claim()));
// The first visit has loaded its files before this was listening, so the page says what they were.
self.addEventListener('message', e => {
  if (!Array.isArray(e.data?.keep)) return;
  e.waitUntil(caches.open(KEPT).then(kept => Promise.allSettled(e.data.keep.filter(ours).map(async url => { if (!await kept.match(url, { ignoreSearch: true })) await kept.add(url); }))));
});
const ours = address => { const url = new URL(address, location.href); return url.origin === location.origin && !url.pathname.startsWith('/api/'); };

self.addEventListener('fetch', e => {
  if (e.request.method !== 'GET' || !ours(e.request.url)) return;
  e.respondWith(answer(e.request));
});
async function answer(request) {
  const kept = await caches.open(KEPT), old = await kept.match(request, { ignoreSearch: true });
  const fresh = fetch(request).then(async reply => { if (reply.ok && !reply.redirected) await kept.put(request.url.split('?')[0], reply.clone()); return reply; });
  if (!old) return fresh;
  fresh.catch(() => {});
  return Promise.race([fresh.catch(() => old), new Promise(done => setTimeout(done, PATIENCE, old))]);
}

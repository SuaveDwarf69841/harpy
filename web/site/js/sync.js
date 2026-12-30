import { keysFrom, newUuid } from './crypt.js';
import { merge } from './merge.js';
import { STARTS } from './store.js';

/*
 * Keeps this browser and the phone in step through the server in web/server/worker.js. One round
 * reads what changed elsewhere, puts it together with what changed here, and sends the rest. The
 * server only takes changes from a device that has read everything, so if the phone got in first
 * this starts the round again.
 */

const PART = 2_000_000;
/** What a kept file is, by its ending. Anything else is a photo. */
const KINDS = { pdf: 'application/pdf', png: 'image/png', mp3: 'audio/mpeg', m4a: 'audio/mp4', aac: 'audio/aac', wav: 'audio/wav', flac: 'audio/flac', ogg: 'audio/ogg', oga: 'audio/ogg', opus: 'audio/ogg' };

/** What went wrong, in words to show. [stop] is for something that trying again won't fix. */
export class SyncProblem extends Error {
  constructor(kind) { super(PROBLEMS[kind] ?? PROBLEMS.server); this.kind = kind; this.stop = ['code', 'unknown', 'full'].includes(kind); }
}
const PROBLEMS = {
  offline: 'No connection. Your changes are kept here and go when there is one.',
  code: 'This sync code isn’t right for this website.',
  unknown: 'Syncing was stopped from another device, and the online copy was removed.',
  full: 'This website already looks after as many businesses as it is set up for.',
  space: 'The online space is full.',
  server: 'The website had a problem. Harpy will try again soon.',
};

export class Sync extends EventTarget {
  state = 'off'; // off, busy, ok, offline, problem
  problem = null;
  #keys = null;
  #running = null;
  #again = false;
  #timer = 0;
  #online = null;

  constructor(store, server = '') {
    super();
    this.store = store;
    this.server = server;
  }

  get code() { return this.store.meta.code ?? null; }
  get lastSynced() { return this.store.meta.syncedAt ?? 0; }

  /** Carries on with the code this browser already has. */
  async resume() {
    if (!this.code) return;
    this.#keys = await keysFrom(this.code);
    this.soon(0);
  }

  /** Starts using [code]. With [join], the business has to be there already. */
  async start(code, { join = false } = {}) {
    const keys = await keysFrom(code);
    try {
      await this.#ask(join ? 'pull' : 'start', { since: Number.MAX_SAFE_INTEGER }, { keys });
    } catch (e) {
      if (join && e.kind === 'unknown') throw new SyncProblem('code');
      throw e;
    }
    // What agreed with an online copy that has since been removed says nothing about this one.
    await this.store.forgetAgreed({ code, seq: 0 });
    this.#keys = keys;
    await this.now();
  }

  async #ask(op, body, { method = 'POST', raw = false, keys = this.#keys } = {}) {
    let reply;
    try {
      reply = await fetch(`${this.server}/api/${keys.business}/${op}`, {
        method, cache: 'no-store', signal: AbortSignal.timeout(120_000),
        headers: { Authorization: `Bearer ${keys.token}`, ...(raw || method === 'GET' ? {} : { 'Content-Type': 'application/json' }) },
        body: method === 'GET' ? undefined : raw ? body : JSON.stringify(body),
      });
    } catch { throw new SyncProblem('offline'); }
    if (reply.ok) return method === 'GET' ? reply : reply.json();
    const { error } = await reply.json().catch(() => ({}));
    throw new SyncProblem(error ?? 'server');
  }

  /** Syncs in [wait] milliseconds, or sooner if it was already going to. */
  soon(wait = 1500) {
    if (!this.#keys) return;
    const at = Date.now() + wait;
    if (this.#timer && this.due <= at) return;
    clearTimeout(this.#timer);
    this.due = at;
    this.#timer = setTimeout(() => { this.#timer = 0; this.now(); }, wait);
  }

  /** One round. A second call while one is running waits for a round that starts after it. */
  now() {
    if (!this.#keys) return Promise.resolve();
    if (this.#running) { this.#again = true; return this.#running; }
    this.#running = (async () => {
      this.#tell('busy');
      try {
        // Only one tab at a time.
        const round = () => this.#round();
        do { this.#again = false; await (navigator.locks ? navigator.locks.request('harpy-sync', round) : round()); } while (this.#again);
        this.#tell('ok');
      } catch (e) {
        if (!(e instanceof SyncProblem)) console.error(e);
        const problem = e instanceof SyncProblem ? e : new SyncProblem('server');
        this.#tell(problem.kind === 'offline' ? 'offline' : 'problem', problem);
      } finally { this.#running = null; }
    })();
    return this.#running;
  }

  #tell(state, problem = null) {
    this.state = state;
    this.problem = problem;
    this.dispatchEvent(new Event('state'));
  }

  async #round() {
    const { store } = this, keys = this.#keys;
    for (let tries = 0; ; tries++) {
      let seq = store.meta.seq ?? 0, more = true;
      const incoming = new Map();
      while (more) {
        const page = await this.#ask('pull', { since: seq });
        // The server has less than it did, so it was cleared and started again. Read it all, and send whatever it lacks.
        if (page.seq < seq) { await store.forgetAgreed({ seq: 0 }); incoming.clear(); seq = 0; continue; }
        for (const { id, x } of page.recs) {
          try { incoming.set(id, x === null ? null : await keys.openRecord(id, x)); } catch { console.warn('A record could not be read', id); }
        }
        ({ seq, more } = page);
      }
      await store.nameThem(name => keys.idFor(name));
      // From here to agree() nothing waits, so nothing can be changed in between.
      if (incoming.size) {
        const { target, unplaced } = merge(store.base, store.records(), incoming, STARTS);
        const base = new Map(store.base);
        for (const [id, remote] of incoming) if (remote) base.set(id, remote); else base.delete(id);
        await store.agree(target, base, { seq }, unplaced);
      } else if (seq !== store.meta.seq) await store.remember({ seq });

      await this.#sendFiles();
      await store.nameThem(name => keys.idFor(name));
      const changes = store.unsent();
      if (!changes.length) break;
      try {
        const sealed = await Promise.all(changes.map(async ([id, record]) => ({ id, x: record && (await keys.sealRecord(id, record)) })));
        const reply = await this.#ask('push', { since: seq, changes: sealed });
        await store.sent(changes, { seq: reply.seq });
        break;
      } catch (e) {
        if (e.kind !== 'behind' || tries > 8) throw e;
      }
    }
    await store.remember({ syncedAt: Date.now() });
  }

  // Files. Each is sent in parts, and never changes once it has its name.

  async #sendFiles() {
    for (const { path, blob } of await this.store.filesToSend()) {
      const id = await this.#keys.idFor(`file|${path}`), bytes = new Uint8Array(await blob.arrayBuffer());
      const of = Math.max(1, Math.ceil(bytes.length / PART));
      for (let part = 0; part < of; part++) {
        const sealed = await this.#keys.sealPart(id, part, of, bytes.subarray(part * PART, (part + 1) * PART));
        await this.#ask(`file/${id}/${part}?of=${of}`, sealed, { method: 'PUT', raw: true });
      }
      await this.store.keepFile(path, blob, true);
    }
  }

  /** A photo or PDF by its path on the phone. Null when it hasn't got here yet. */
  async file(path) {
    const kept = await this.store.file(path);
    if (kept) return kept.blob;
    if (!this.#keys) return null;
    const id = await this.#keys.idFor(`file|${path}`), parts = [];
    try {
      for (let part = 0, of = 1; part < of; part++) {
        const reply = await this.#ask(`file/${id}/${part}`, null, { method: 'GET' });
        of = Number(reply.headers.get('X-Parts'));
        parts.push(await this.#keys.openPart(id, part, of, new Uint8Array(await reply.arrayBuffer())));
      }
    } catch (e) {
      if (e instanceof SyncProblem) return null;
      throw e;
    }
    const blob = new Blob(parts, { type: KINDS[path.split('.').pop()] ?? 'image/jpeg' });
    await this.store.keepFile(path, blob, true);
    return blob;
  }

  /** Keeps a file here and sends it with the next round. Returns its name. */
  async addFile(folder, prefix, ending, blob) {
    const name = `${prefix}-${newUuid()}.${ending}`;
    await this.store.keepFile(`${folder}/${name}`, blob, false);
    return name;
  }

  space() { return this.#ask('files', {}); }

  /** Removes the online copy, for every device. What each device holds stays. */
  async close() {
    // Another device may have removed it already.
    try { await this.#ask('close', {}); } catch (e) { if (e.kind !== 'unknown') throw e; }
    this.#keys = null;
    this.#tell('off');
  }
}

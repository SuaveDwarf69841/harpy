import { DurableObject } from 'cloudflare:workers';

/*
 * Harpy's sync server. The phone and the website each keep every record themselves, and swap what
 * changed through here. Everything arrives already encrypted with a key made from the sync code,
 * which is never sent, so what is kept here can't be read by whoever runs or breaks into it.
 *
 * Each business is one Durable Object with a small database of its own. A device says how far it
 * has read, and nothing is saved from one that hasn't read everything. It reads the rest, puts the
 * two together and tries again. So all the merging is done on the devices, and nothing is lost here.
 *
 *   POST /api/{business}/start          opens the business, or says how far it has got
 *   POST /api/{business}/pull           {since} -> {seq, recs: [{id, x}], more}
 *   POST /api/{business}/push           {since, changes: [{id, x}]} -> {seq}, or 409 when behind
 *   POST /api/{business}/files          -> {files: [{id, bytes, at}], used, room}
 *   PUT  /api/{business}/file/{id}/{part}?of={parts}
 *   GET  /api/{business}/file/{id}/{part}
 *   POST /api/{business}/forgetFiles    {ids}
 *   POST /api/{business}/close          deletes everything
 *
 * x is an encrypted record, or null for one that was deleted.
 */

const PAGE = 3000;
const MOST_PUSH = 30_000_000;
const MOST_PART = 2_200_000;
/** The free plan keeps up to 1 GB for each business. Files stop before that, so that there is always room for records. */
const FILE_ROOM = 800_000_000;
const MOST_USED = 950_000_000;

const HEX32 = /^[0-9a-f]{32}$/;
const say = (body, status = 200) => Response.json(body, { status, headers: { 'Cache-Control': 'no-store' } });
const no = (error, status) => say({ error }, status);

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (!url.pathname.startsWith('/api/')) {
      const page = await env.ASSETS.fetch(request);
      // A mistyped address opens Harpy, not an empty page.
      return page.status === 404 && request.headers.get('Sec-Fetch-Mode') === 'navigate' ? Response.redirect(new URL('/', url), 302) : page;
    }
    const [business, op] = url.pathname.slice(5).split('/');
    if (business === 'hello') return say({ harpy: 1 });
    if (!HEX32.test(business) || !op) return no('unknown', 404);
    const token = (request.headers.get('Authorization') || '').replace(/^Bearer /, '');
    if (!/^[0-9a-f]{64}$/.test(token)) return no('code', 403);
    // A browser on another site has no business here. The phone and the website itself send no other origin.
    const origin = request.headers.get('Origin');
    if (origin && origin !== url.origin) return no('origin', 403);
    return env.BUSINESS.get(env.BUSINESS.idFromName(business)).fetch(request);
  },
};

const hash = async text => [...new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(text)))].map(b => b.toString(16).padStart(2, '0')).join('');

export class Business extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    this.sql = ctx.storage.sql;
  }

  /** Null until the business is started. Looking doesn't write anything, so a wrong address leaves nothing behind. */
  about() {
    if (!this.sql.exec("SELECT 1 FROM sqlite_master WHERE name = 'about'").toArray().length) return null;
    return this.sql.exec('SELECT token, seq FROM about').toArray()[0] ?? null;
  }

  async fetch(request) {
    const url = new URL(request.url);
    const [business, op, id, part] = url.pathname.slice(5).split('/');
    const token = await hash(request.headers.get('Authorization').slice(7));
    let about = this.about();
    if (about && about.token !== token) return no('code', 403);
    if (op === 'start' && request.method === 'POST') {
      if (!about) {
        if (!(await this.door().letIn(business))) return no('full', 403);
        this.open(token);
        about = this.about();
        if (about.token !== token) return no('code', 403);
      }
      return say({ seq: about.seq });
    }
    if (!about) return no('unknown', 404);
    try {
      switch (`${request.method} ${op}`) {
        case 'POST pull': return this.pull(about, await request.json());
        case 'POST push': return await this.push(request);
        case 'POST files': return this.files();
        case 'POST forgetFiles': return this.forgetFiles(await request.json());
        case 'PUT file': return await this.putPart(request, id, Number(part), Number(url.searchParams.get('of')));
        case 'GET file': return this.getPart(id, Number(part));
        case 'POST close':
          await this.door().goneFrom(business);
          await this.ctx.storage.deleteAll();
          return say({});
      }
    } catch (e) {
      if (e instanceof SyntaxError) return no('unreadable', 400);
      if (/SQLITE_FULL|full/i.test(String(e?.message))) return no('space', 507);
      throw e;
    }
    return no('unknown', 404);
  }

  open(token) {
    this.ctx.storage.transactionSync(() => {
      this.sql.exec(`
        CREATE TABLE IF NOT EXISTS about (token TEXT NOT NULL, seq INTEGER NOT NULL);
        CREATE TABLE IF NOT EXISTS recs (id TEXT PRIMARY KEY, seq INTEGER NOT NULL, x TEXT) WITHOUT ROWID;
        CREATE INDEX IF NOT EXISTS recs_seq ON recs (seq);
        CREATE TABLE IF NOT EXISTS files (id TEXT NOT NULL, part INTEGER NOT NULL, of INTEGER NOT NULL, at INTEGER NOT NULL, bytes INTEGER NOT NULL, x BLOB NOT NULL, PRIMARY KEY (id, part));
      `);
      this.sql.exec('INSERT INTO about (token, seq) SELECT ?, 0 WHERE NOT EXISTS (SELECT 1 FROM about)', token);
    });
  }

  pull(about, { since }) {
    const from = Number.isSafeInteger(since) ? since : 0;
    const rows = this.sql.exec('SELECT id, seq, x FROM recs WHERE seq > ? ORDER BY seq LIMIT ?', from, PAGE + 1).toArray();
    const more = rows.length > PAGE;
    if (more) rows.pop();
    // The seq to carry on from. Without any more it is where the business is up to.
    return say({ seq: more ? rows.at(-1).seq : about.seq, recs: rows.map(({ id, x }) => ({ id, x })), more });
  }

  async push(request) {
    const text = await request.text();
    if (text.length > MOST_PUSH) return no('size', 413);
    const { since, changes } = JSON.parse(text);
    if (!Array.isArray(changes) || !changes.every(c => HEX32.test(c?.id) && (c.x === null || typeof c.x === 'string'))) return no('unreadable', 400);
    if (this.sql.databaseSize + text.length > MOST_USED) return no('space', 507);
    // Read here, after the last wait, so that nothing can come in between.
    const { seq } = this.about() ?? {};
    if (seq === undefined) return no('unknown', 404);
    if (since !== seq) return no('behind', 409);
    this.ctx.storage.transactionSync(() => {
      changes.forEach(({ id, x }, i) =>
        this.sql.exec('INSERT INTO recs (id, seq, x) VALUES (?, ?, ?) ON CONFLICT (id) DO UPDATE SET seq = excluded.seq, x = excluded.x', id, seq + i + 1, x));
      this.sql.exec('UPDATE about SET seq = ?', seq + changes.length);
    });
    return say({ seq: seq + changes.length });
  }

  files() {
    // Only whole ones, so that a device that was cut off sends the rest.
    const files = this.sql.exec('SELECT id, SUM(bytes) AS bytes, MAX(at) AS at FROM files GROUP BY id HAVING COUNT(*) = MAX(of)').toArray();
    return say({ files, used: this.sql.databaseSize, room: FILE_ROOM });
  }

  async putPart(request, id, part, of) {
    if (!HEX32.test(id) || !Number.isInteger(part) || !Number.isInteger(of) || part < 0 || part >= of || of > 100) return no('unreadable', 400);
    const x = await request.arrayBuffer();
    if (x.byteLength > MOST_PART) return no('size', 413);
    if (!this.about()) return no('unknown', 404);
    if (this.sql.databaseSize + x.byteLength > FILE_ROOM) return no('space', 507);
    this.sql.exec('INSERT OR REPLACE INTO files (id, part, of, at, bytes, x) VALUES (?, ?, ?, ?, ?, ?)', id, part, of, Date.now(), x.byteLength, x);
    return say({});
  }

  getPart(id, part) {
    const row = this.sql.exec('SELECT of, x FROM files WHERE id = ? AND part = ?', String(id), part || 0).toArray()[0];
    if (!row) return no('missing', 404);
    return new Response(row.x, { headers: { 'Content-Type': 'application/octet-stream', 'X-Parts': String(row.of), 'Cache-Control': 'no-store' } });
  }

  forgetFiles({ ids }) {
    if (!Array.isArray(ids)) return no('unreadable', 400);
    this.ctx.storage.transactionSync(() => ids.forEach(id => this.sql.exec('DELETE FROM files WHERE id = ?', String(id))));
    return say({});
  }

  // The door: one more object, which only knows which businesses have an online copy here.

  door() {
    return this.env.BUSINESS.get(this.env.BUSINESS.idFromName('door'));
  }

  isEmpty() {
    return !this.about()?.seq;
  }

  async leave() {
    await this.ctx.storage.deleteAll();
  }

  async letIn(business) {
    this.sql.exec('CREATE TABLE IF NOT EXISTS inside (business TEXT PRIMARY KEY, at INTEGER NOT NULL)');
    const inside = this.sql.exec('SELECT business, at FROM inside ORDER BY at').toArray();
    if (inside.some(b => b.business === business)) return true;
    if (inside.length >= (Number(this.env.MOST_BUSINESSES) || 3)) {
      // One that was started and never used makes room, unless someone is setting it up right now.
      for (const old of inside.filter(b => b.at < Date.now() - 600_000)) {
        const other = this.env.BUSINESS.get(this.env.BUSINESS.idFromName(old.business));
        if (!(await other.isEmpty())) continue;
        await other.leave();
        this.sql.exec('DELETE FROM inside WHERE business = ?', old.business);
        break;
      }
      if (this.sql.exec('SELECT COUNT(*) AS n FROM inside').one().n >= (Number(this.env.MOST_BUSINESSES) || 3)) return false;
    }
    this.sql.exec('INSERT OR IGNORE INTO inside (business, at) VALUES (?, ?)', business, Date.now());
    return true;
  }

  async goneFrom(business) {
    this.sql.exec('CREATE TABLE IF NOT EXISTS inside (business TEXT PRIMARY KEY, at INTEGER NOT NULL)');
    this.sql.exec('DELETE FROM inside WHERE business = ?', business);
  }
}

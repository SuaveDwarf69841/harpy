import { TABLES } from './schema.js';
import { newId } from './crypt.js';
import { same } from './merge.js';

/*
 * Every record, held in memory and kept in this browser. Screens read `all(table)` and `get(table, id)`,
 * and change things only through `change`. A record is a plain object of the phone's own columns, with
 * an id: a random one, or for a table named by its columns, such as a tax year, those columns.
 *
 * Each is stored with how it was when it last agreed with the server, so what has to be sent is
 * whatever differs. Nothing is sent from here: see sync.js.
 */

const BROWSER_DB = 'harpy';

/** What the phone starts these with. It only matters if someone saves one here before the phone has sent its own. */
export const STARTS = {
  settings: {
    id: 1, paymentTermDays: 14, defaultTravelMinutes: 30, defaultSetupMinutes: 45, remindersOn: 1, reminderMinute: 1020, nextQuoteNumber: 1, nextInvoiceNumber: 1,
    packingTemplate: 'Harp and cover\nTuning key\nElectronic tuner\nSpare strings\nMusic stand and light\nSheet music or tablet\nStool\nTrolley\nPerformance clothes\nExtension lead',
  },
  branding: { id: 1, style: 'CLASSIC', colour: 0xff17493f | 0 },
};

const asked = request => new Promise((done, fail) => { request.onsuccess = () => done(request.result); request.onerror = () => fail(request.error); });

export class Store {
  /** t -> Map(id -> row) */
  tables = Object.fromEntries(Object.keys(TABLES).map(t => [t, new Map()]));
  /** Records from a newer Harpy, in tables that this page doesn't know, and any that belong to something nobody has. Kept as they are, by sync id. */
  strangers = new Map();
  /** sync id -> {t, r}, as last agreed with the server. */
  base = new Map();
  /** "km_rates/2027" -> its sync id. */
  names = new Map();
  meta = {};
  /** Goes up with every change, to notice one made while something slower was going on. */
  version = 0;
  listeners = new Set();
  /** Called with (before, after) stores before a change is kept. It throws to refuse it. */
  check = null;
  #channel = 'BroadcastChannel' in globalThis ? new BroadcastChannel('harpy') : null;

  async open() {
    this.idb = await new Promise((done, fail) => {
      const request = indexedDB.open(BROWSER_DB, 1);
      request.onupgradeneeded = () => {
        request.result.createObjectStore('records');
        request.result.createObjectStore('meta');
        request.result.createObjectStore('files');
      };
      request.onsuccess = () => done(request.result);
      request.onerror = () => fail(request.error);
    });
    // Another tab that removes everything has to be able to.
    this.idb.onversionchange = () => { this.idb.close(); location.reload(); };
    await this.load();
    this.#channel?.addEventListener('message', async e => {
      if (e.data === 'gone') return location.reload();
      await this.load();
      this.#changed(false);
    });
  }

  async load() {
    let started, ids, records, keys, values;
    do {
      started = this.version;
      const at = this.idb.transaction(['records', 'meta']);
      [ids, records, keys, values] = await Promise.all([
        asked(at.objectStore('records').getAllKeys()), asked(at.objectStore('records').getAll()), asked(at.objectStore('meta').getAllKeys()), asked(at.objectStore('meta').getAll()),
      ]);
      // Something was saved on this page while the records were being read, so read them again with it in.
    } while (this.version !== started);
    this.tables = Object.fromEntries(Object.keys(TABLES).map(t => [t, new Map()]));
    this.strangers = new Map();
    this.base = new Map();
    this.names = new Map();
    this.meta = Object.fromEntries(keys.map((k, i) => [k, values[i]]));
    ids.forEach((id, i) => {
      const { t, r, b, away } = records[i];
      if (b) this.base.set(id, { t, r: b });
      if (r && away) this.strangers.set(id, { t, r });
      else if (r) this.#place(id, { t, r });
    });
  }

  #place(syncId, { t, r }) {
    if (!TABLES[t]) return this.strangers.set(syncId, { t, r });
    const id = TABLES[t].key ? this.idOf(t, r) : syncId;
    if (TABLES[t].key) this.names.set(`${t}/${id}`, syncId);
    // An older Harpy, or this page before it was updated, may have left out columns that are newer than it.
    this.tables[t].set(id, { ...TABLES[t].columns, ...STARTS[t], ...r, ...(TABLES[t].key?.includes('id') ? {} : { id }) });
  }

  /** The id here of a row that is named by its columns. */
  idOf(t, row) { return TABLES[t].key.map(k => row[k]).join('|'); }

  all(t) { return [...this.tables[t].values()]; }
  get(t, id) { return this.tables[t].get(id) ?? null; }
  /** A row that there is only one of. */
  one(t, tables = this.tables) { return { ...TABLES[t].columns, ...STARTS[t], ...tables[t].values().next().value }; }

  /** The columns alone, the way they are sent. */
  #record(t, row) {
    const r = { ...row };
    if (!TABLES[t].key?.includes('id')) delete r.id;
    return { t, r };
  }

  /** Everything here by its sync id. */
  records() {
    const found = new Map(this.strangers);
    for (const [t, rows] of Object.entries(this.tables)) {
      for (const [id, row] of rows) found.set(TABLES[t].key ? this.names.get(`${t}/${id}`) : id, this.#record(t, row));
    }
    return found;
  }

  /**
   * Makes a change in one go. [work] gets put(table, row), which returns the id, and remove(table, id).
   * If it throws, nothing has changed. Returns something to give to undo().
   */
  async change(work) {
    const before = new Map(), after = {};
    const table = t => (after[t] ??= new Map(this.tables[t]));
    const now = t => after[t] ?? this.tables[t];
    const note = (t, id) => { const key = `${t}/${id}`; if (!before.has(key)) before.set(key, { t, id, row: this.tables[t].get(id) ?? null }); };
    const step = {
      all: t => [...now(t).values()],
      get: (t, id) => now(t).get(id) ?? null,
      put: (t, row) => {
        const { key, columns, links } = TABLES[t];
        // A price or a date that got lost on the way would be kept, sent to the phone, and read there as 0.
        for (const [column, start] of Object.entries(columns)) {
          if (Number.isNaN(row[column]) || (column in row && (row[column] ?? null) === null && typeof start === 'number' && !(column in links))) throw new Error(`${t}.${column} has no value`);
        }
        const id = key ? this.idOf(t, { ...columns, ...STARTS[t], ...row }) : row.id || newId();
        const old = now(t).get(id);
        note(t, id);
        table(t).set(id, { ...(old ?? { ...columns, ...STARTS[t] }), ...row, ...(key?.includes('id') ? {} : { id }) });
        return id;
      },
      remove: (t, id) => {
        if (!now(t).has(id)) return;
        for (const [other, { links, key }] of Object.entries(TABLES)) {
          for (const [column, link] of Object.entries(links)) {
            if (link.to !== t) continue;
            for (const [otherId, row] of [...now(other)]) {
              if (row[column] !== id) continue;
              if (link.gone === 'RESTRICT') throw new InUse(t, other);
              if (link.gone === 'CASCADE' || key?.includes(column)) step.remove(other, otherId);
              else { note(other, otherId); table(other).set(otherId, { ...now(other).get(otherId), [column]: null }); }
            }
          }
        }
        note(t, id);
        table(t).delete(id);
      },
    };
    const result = work(step);
    const kept = this.tables;
    this.check?.(kept, { ...kept, ...after });
    this.tables = { ...kept, ...after };
    this.version++;
    try { await this.#save([...before.values()]); } catch (e) { await this.load(); throw e; }
    this.#changed(true);
    return { result, before: [...before.values()] };
  }

  /** Puts back what a change replaced. Anything changed again since then is left alone only if it was deleted. */
  undo({ before }) {
    return this.change(({ put, remove }) => {
      for (const { t, id, row } of before) if (row) put(t, row);
      for (const { t, id, row } of before) if (!row) remove(t, id);
    });
  }

  async #save(changes) {
    const at = this.idb.transaction('records', 'readwrite'), records = at.objectStore('records');
    for (const { t, id } of changes) {
      let syncId = id;
      if (TABLES[t].key) {
        syncId = this.names.get(`${t}/${id}`);
        if (!syncId) this.names.set(`${t}/${id}`, (syncId = `new|${t}|${id}`));
      }
      const row = this.tables[t].get(id), b = this.base.get(syncId)?.r ?? null;
      if (!row && !b) records.delete(syncId);
      else records.put({ t, r: row ? this.#record(t, row).r : null, b }, syncId);
    }
    await finished(at);
    this.#channel?.postMessage('changed');
  }

  /** What differs from the server: [id, record or null]. */
  unsent() {
    const here = this.records();
    const changes = [...here].filter(([id, record]) => !id.startsWith('new|') && (!this.base.has(id) || !same(record, this.base.get(id))));
    for (const id of this.base.keys()) if (!here.has(id)) changes.push([id, null]);
    return changes;
  }

  /** A row that is named by its columns gets its sync id here, because working one out takes a moment. Call it before records(). */
  async nameThem(idFor) {
    for (let waiting; (waiting = [...this.names].filter(([, id]) => id.startsWith('new|'))).length;) {
      const fresh = await Promise.all(waiting.map(async ([key, old]) => [key, old, await idFor(old.slice(4))]));
      const at = this.idb.transaction('records', 'readwrite'), records = at.objectStore('records');
      for (const [key, old, id] of fresh) {
        this.names.set(key, id);
        const slash = key.indexOf('/'), t = key.slice(0, slash), row = this.tables[t].get(key.slice(slash + 1));
        records.delete(old);
        if (row) records.put({ t, r: this.#record(t, row).r, b: this.base.get(id)?.r ?? null }, id);
      }
    }
  }

  /**
   * After syncing: this device now holds [target], and the server holds [base]. It takes effect at
   * once, before anyone can change something else, and only what is different is written. [unplaced]
   * have nowhere to go yet, and are kept out of sight until they do.
   */
  async agree(target, base, meta, unplaced = []) {
    const here = this.records(), was = this.base, hidden = this.strangers;
    this.tables = Object.fromEntries(Object.keys(TABLES).map(t => [t, new Map()]));
    this.strangers = new Map();
    this.base = base;
    for (const [id, record] of target) this.#place(id, record);
    for (const id of unplaced) if (base.has(id)) this.strangers.set(id, base.get(id));
    Object.assign(this.meta, meta);
    this.version++;
    const now = new Map([...target, ...this.strangers]);
    const changed = [...new Set([...was.keys(), ...base.keys(), ...here.keys(), ...target.keys()])].filter(id => here.get(id) !== now.get(id) || was.get(id) !== base.get(id) || hidden.has(id) !== this.strangers.has(id));
    await this.#write(changed, now, meta);
    this.#changed(false);
  }

  /** The server has lost what it had, or this is another one. So everything here has to be sent again, photos and PDFs too. */
  async forgetAgreed(meta) {
    // Something that belongs to a record nobody has can't be sent. If it is anywhere, it comes again.
    for (const [id, { t }] of [...this.strangers]) if (TABLES[t]) this.strangers.delete(id);
    this.base = new Map();
    // These ids are made with the code, which may be another one from now on.
    for (const key of this.names.keys()) this.names.set(key, `new|${key.replace('/', '|')}`);
    Object.assign(this.meta, meta);
    this.version++;
    const at = this.idb.transaction(['records', 'meta', 'files'], 'readwrite'), records = at.objectStore('records');
    records.clear();
    for (const [id, { t, r }] of this.records()) records.put({ t, r, b: null }, id);
    for (const [key, value] of Object.entries(meta)) at.objectStore('meta').put(value, key);
    at.objectStore('files').openCursor().onsuccess = ({ target: { result: file } }) => {
      if (!file) return;
      if (file.value.sent) file.update({ ...file.value, sent: false });
      file.continue();
    };
    await finished(at);
    this.#channel?.postMessage('changed');
    this.#changed(false);
  }

  /** The server took these, so they are what it holds now. */
  async sent(changes, meta) {
    for (const [id, record] of changes) if (record) this.base.set(id, record); else this.base.delete(id);
    Object.assign(this.meta, meta);
    await this.#write(changes.map(([id]) => id), this.records(), meta);
  }

  async #write(ids, here, meta) {
    const at = this.idb.transaction(['records', 'meta'], 'readwrite'), records = at.objectStore('records');
    for (const id of ids) {
      const record = here.get(id), b = this.base.get(id);
      if (!record && !b) records.delete(id);
      else records.put({ t: (record ?? b).t, r: record?.r ?? null, b: b?.r ?? null, ...(TABLES[(record ?? b).t] && this.strangers.has(id) ? { away: true } : {}) }, id);
    }
    for (const [key, value] of Object.entries(meta)) at.objectStore('meta').put(value, key);
    await finished(at);
    this.#channel?.postMessage('changed');
  }

  async remember(meta) {
    Object.assign(this.meta, meta);
    const at = this.idb.transaction('meta', 'readwrite');
    for (const [key, value] of Object.entries(meta)) at.objectStore('meta').put(value, key);
    await finished(at);
  }

  // Receipt photos, sheet music and the logo, by their path on the phone. Only the ones looked at or added here.

  file(path) { return asked(this.idb.transaction('files').objectStore('files').get(path)); }
  async keepFile(path, blob, sent) {
    const at = this.idb.transaction('files', 'readwrite');
    at.objectStore('files').put({ blob, sent }, path);
    await finished(at);
  }
  async filesToSend() {
    const files = this.idb.transaction('files').objectStore('files');
    const [paths, all] = await Promise.all([asked(files.getAllKeys()), asked(files.getAll())]);
    return paths.map((path, i) => ({ path, ...all[i] })).filter(f => !f.sent);
  }

  /** Takes every record and the sync code off this browser. What the server and the other devices hold stays. */
  async forgetAll() {
    this.idb.onversionchange = null;
    this.idb.close();
    this.#channel?.postMessage('gone');
    await asked(indexedDB.deleteDatabase(BROWSER_DB));
  }

  onChange(listener) { this.listeners.add(listener); }
  /** [here] is true when it was changed on this page, and so has to be sent. */
  #changed(here) { for (const listener of this.listeners) listener(here); }
}

const finished = at => new Promise((done, fail) => { at.oncomplete = () => done(); at.onerror = at.onabort = () => fail(at.error ?? new Error('Not saved')); });

/** Something can't be deleted because of what still belongs to it. */
export class InUse extends Error {
  constructor(table, by) { super(`${table} in use by ${by}`); this.table = table; this.by = by; }
}

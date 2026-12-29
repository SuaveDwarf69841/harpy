import { TABLES } from './schema.js';
import { isKeptFrom, keptAs } from './sums/kept-fees.js';

/*
 * Puts together what changed here and what changed on another device. It is worked out from three
 * copies of each record: how it was when they last agreed (base), how it is here (local), and how
 * it is there (incoming). feature/sync/Merge.kt does the same on the phone, and both are tested
 * with test/merge-cases.json.
 *
 * - Each box of a form is merged by itself. If both changed the same one, this device's stays,
 *   because it is the later to sync.
 * - A record that was changed on one device and deleted on the other stays.
 * - The lines of an invoice are one thing. If both devices changed them, this device's stay, because
 *   half of each would add up to a total that nobody chose.
 * - What a record points at follows the same rules as in the phone's database.
 *
 * A record is {t: table, r: {column: value}}. All three are Maps from a record's id.
 */

/** Records that only make sense together, and the column that says which belong together. */
const SETS = { invoice_lines: 'invoiceId', invoice_bookings: 'invoiceId' };

const HIGHEST_WINS = ['nextQuoteNumber', 'nextInvoiceNumber'];

/** A column that one device doesn't have yet reads as what it starts with. */
const read = (record, column) => record.r[column] ?? TABLES[record.t]?.columns[column] ?? null;

export function same(a, b) {
  if (a.t !== b.t) return false;
  for (const column of new Set([...Object.keys(a.r), ...Object.keys(b.r)])) if (read(a, column) !== read(b, column)) return false;
  return true;
}

function together(base, local, remote) {
  const r = {};
  for (const column of new Set([...Object.keys(remote.r), ...Object.keys(local.r), ...Object.keys(base.r)])) {
    const [b, l, o] = [read(base, column), read(local, column), read(remote, column)];
    r[column] = l === b ? o : o === b ? l : HIGHEST_WINS.includes(column) ? Math.max(l, o) : l;
  }
  return { t: remote.t, r };
}

/** Both devices made the same one by themselves, such as the settings. Anything filled in stays, and the other device's comes first. */
function firstMeeting(local, remote, untouched) {
  const starts = untouched[remote.t] ?? {}, r = {};
  for (const column of new Set([...Object.keys(remote.r), ...Object.keys(local.r)])) {
    const [l, o, start] = [read(local, column), read(remote, column), starts[column] ?? TABLES[remote.t]?.columns[column] ?? null];
    r[column] = HIGHEST_WINS.includes(column) ? Math.max(l, o) : o === start ? l : o;
  }
  return { t: remote.t, r };
}

/** Whose sets this device has changed: "invoice_lines|" and the id of the invoice. */
function changedSets(base, local) {
  const changed = new Set(), setOf = record => (SETS[record.t] ? `${record.t}|${record.r[SETS[record.t]]}` : null);
  for (const [id, l] of local) if (SETS[l.t] && !(base.has(id) && same(l, base.get(id)))) changed.add(setOf(l));
  for (const [id, b] of base) if (SETS[b.t] && !local.has(id) && local.has(b.r[SETS[b.t]])) changed.add(setOf(b));
  return { has: record => changed.has(setOf(record)), ofParent: id => Object.keys(SETS).some(t => changed.has(`${t}|${id}`)) };
}

const linksOf = record => Object.entries(TABLES[record.t]?.links ?? {});

/**
 * @param untouched what each column of a table holds before anyone has filled it in, where that isn't in the schema
 * @returns target: what this device should now hold. unplaced: ids of records that belong to
 * something nobody has, which are left alone.
 */
export function merge(base, local, incoming, untouched = {}) {
  const target = new Map(local), kept = new Set(), restored = new Set(), unplaced = new Set();
  const ours = changedSets(base, local);
  for (const [id, remote] of incoming) {
    const b = base.get(id), l = local.get(id);
    const known = remote ?? l ?? b;
    if (known && SETS[known.t] && ours.has(known) && local.has(known.r[SETS[known.t]])) continue;
    if (remote === null) {
      if (!l) continue;
      if (!b || !same(l, b) || ours.ofParent(id)) kept.add(id);
      else target.delete(id);
    } else if (!l) {
      // Deleted here. It only comes back if it has changed there since.
      if (b && same(remote, b)) continue;
      target.set(id, remote);
      if (b) restored.add(id);
    } else target.set(id, b ? together(b, l, remote) : firstMeeting(l, remote, untouched));
  }
  // Whatever went along with a record that stays after all, such as the set list of a booking, stays too.
  const keepWhatBelongs = () => {
    const belongs = (record, to) => linksOf(record).some(([column, link]) => link.gone === 'CASCADE' && to.has(record.r[column]));
    for (let more = kept.size + restored.size > 0; more;) {
      more = false;
      for (const [id, remote] of incoming) {
        if (remote === null && local.has(id) && !target.has(id) && belongs(local.get(id), kept)) { target.set(id, local.get(id)); kept.add(id); more = true; }
      }
      if (restored.size) for (const [id, b] of base) {
        if (!target.has(id) && !(incoming.has(id) && incoming.get(id) === null) && belongs(b, restored)) { target.set(id, b); restored.add(id); more = true; }
      }
    }
  };
  keepWhatBelongs();
  for (let more = true; more;) {
    more = false;
    for (const [id, record] of [...target]) {
      for (const [column, link] of linksOf(record)) {
        const to = record.r[column];
        if (to === null || to === undefined || target.has(to)) continue;
        more = true;
        const inKey = TABLES[record.t].key?.includes(column);
        if (link.gone === 'RESTRICT') {
          const parent = local.get(to) ?? base.get(to);
          if (parent) {
            // An invoice that something was paid towards comes back with its lines.
            target.set(to, parent);
            (local.has(to) ? kept : restored).add(to);
            keepWhatBelongs();
            continue;
          }
          unplaced.add(id);
          target.delete(id);
        } else if (link.gone === 'CASCADE' || inKey) target.delete(id);
        else { target.set(id, { t: record.t, r: { ...record.r, [column]: null } }); break; }
        break;
      }
    }
  }
  numberApart(target, new Set([...base.keys(), ...incoming.keys()]));
  return { target, unplaced };
}

/**
 * Two devices without a signal can give two invoices the same number. The one that the server
 * hasn't seen takes another. A draft gets the next free number. One that has gone to a client, or has a
 * number from before Harpy, keeps the number that they know, with a letter after it.
 */
function numberApart(target, known) {
  const invoices = [...target].filter(([, record]) => record.t === 'invoices');
  const taken = new Map();
  for (const [id, record] of invoices.sort(([a], [b]) => known.has(b) - known.has(a) || (a < b ? -1 : 1))) {
    const { number, status } = record.r;
    if (!taken.has(number)) { taken.set(number, id); continue; }
    let fresh;
    const [ours, prefix, digits] = /^(INV-|Q-)(\d{1,8})[A-Z]*$/.exec(number) ?? [];
    if (status === 'DRAFT' && ours) {
      let next = Number(digits);
      const used = new Set(invoices.map(([, i]) => i.r.number));
      do fresh = prefix + String(++next).padStart(4, '0'); while (used.has(fresh) || taken.has(fresh));
      for (const [key, settings] of target) if (settings.t === 'settings') {
        const column = prefix === 'Q-' ? 'nextQuoteNumber' : 'nextInvoiceNumber';
        if ((settings.r[column] ?? 0) <= next) target.set(key, { t: 'settings', r: { ...settings.r, [column]: next + 1 } });
      }
    } else for (let letter = 66; !fresh || taken.has(fresh); letter++) fresh = number + String.fromCharCode(letter);
    taken.set(fresh, id);
    target.set(id, { t: 'invoices', r: { ...record.r, number: fresh } });
    // What was kept from its payments names it, and the other invoice can have some of its own.
    for (const { r: paid } of [...target.values()].filter(p => p.t === 'payments' && p.r.invoiceId === id)) {
      for (const [key, { t, r }] of target) if (t === 'expenses' && !known.has(key) && r.date === paid.date && isKeptFrom(r.notes ?? '', paid.amountCents, number)) {
        target.set(key, { t, r: { ...r, notes: keptAs(r.notes, paid.amountCents, fresh) } });
      }
    }
  }
}

const isGroup = x => x !== null && typeof x === 'object' && !Array.isArray(x), alike = (a, b) => JSON.stringify(a) === JSON.stringify(b);
/**
 * The same for a form that was open while its record changed on the phone or in another tab, so that saving it doesn't
 * put the old details back. What was filled in since it was [opened] stays, and everything else is as it is [now].
 */
export const catchUp = (opened, draft, now) => Object.fromEntries(Object.keys({ ...draft, ...now }).map(k => [k,
  alike(opened[k], draft[k]) ? now[k] : [opened[k], draft[k], now[k]].every(isGroup) ? catchUp(opened[k], draft[k], now[k]) : draft[k]]));

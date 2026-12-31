/*
 * What has to follow when a booking moves or is called off: money, quotes and contracts written for
 * it. The same as feature/bookings/{FollowOn,Cancelling}.kt on the phone. Nothing is voided, refunded
 * or closed by itself, because only the harpist knows what was agreed.
 */
import { asDuration, asKm, asLongDate, asMoney, asSentence, distinct, sorted, sum } from '../formats.js';
import { WAYS_TO_COUNT_KM, firstLine, formTotal, invoiceFormFor, onlyFor, savedInvoice, savedLines, summarise, totalOf, withBookings, withPrices, withTravel } from './billing.js';
import { followingTimes, timesInSentence } from './calls.js';
import { bookingsUnder, contractsCovering, refilled } from './contracts.js';
import { followingTrip } from './expenses.js';
import { isActive, playingMinutes } from './planning.js';
import { isLockedDay } from './tax.js';

const sameLines = (a, b) => JSON.stringify(savedLines(a)) === JSON.stringify(savedLines(b));

const isChanged = ([before, after]) => JSON.stringify(before) !== JSON.stringify(after);

/** The client of a booking whose new client isn't saved yet. */
export const UNSAVED_CLIENT = 'unsaved';

/**
 * What should follow changes to bookings, given as [before, after] pairs: balances due around the day
 * and the times on the day, contracts nobody has signed, invoices for several bookings with [dates] on
 * them, [travel] fees for another distance, and [prices] for another harp, package or PA. Each is as it
 * would be saved. [forms] has the ones with other lines, in the order to save them, as each has the
 * changes before it in it too. [trips] and [hours] were logged for a booking that has happened, before
 * it was put right. [madeOut] are quotes and invoices, by id, that go to the booking's new client, who
 * is called [client]. With a [newClient], the bookings after have UNSAVED_CLIENT.
 */
export function followOn(data, changes, today, newClient = null) {
  const ahead = changes.filter(([, after]) => after.date >= today && after.status !== 'CANCELLED'), moved = new Map(ahead.map(([before, after]) => [before.id, after]));
  const madeOut = new Map(changes.flatMap(([before, after]) => toNewClient(data, before, changes).map(id => [id, after.clientId])));
  const invoices = movedTimes(data, changes, ahead.flatMap(([before, after]) => movedBalances(data, before, after, today)), today), due = new Map(invoices.map(i => [i.id, i]));
  const dates = movedDates(data, changes), travel = movedTravel(data, changes, due, dates, today), prices = movedPrices(data, changes, due, [...dates, ...travel], today), forms = [...dates, ...travel, ...prices];
  // A contract gives the whole price, and any deposit.
  const priced = new Map([...travel, ...prices].map(f => [f.invoice.id, f]));
  const changed = data.with({
    clients: newClient ? [...data.clients, { ...newClient, id: UNSAVED_CLIENT }] : data.clients, bookings: data.bookings.map(b => moved.get(b.id) ?? b),
    invoices: data.invoices.map(i => { const form = priced.get(i.id), now = form ? savedInvoice(form) : due.get(i.id) ?? i; return madeOut.has(i.id) ? { ...now, clientId: madeOut.get(i.id) } : now; }),
    invoiceLines: [...data.invoiceLines.filter(l => !priced.has(l.invoiceId)), ...[...priced].flatMap(([invoiceId, form]) => savedLines(form).map((l, position) => ({ ...l, id: `new ${position}`, invoiceId, position })))],
  });
  const contracts = distinct(ahead.flatMap(([before]) => contractsCovering(data, before.id))).map(c => {
    const under = bookingsUnder(data, c), to = distinct(under.map(b => changed.booking(b.id)?.clientId));
    return refilled(changed, c, data, undefined, to.length === 1 && to[0] && under.every(b => b.clientId === c.clientId) ? to[0] : undefined);
  }).filter(Boolean);
  // Bookings that have happened, so a drive or some hours may have been logged for them. A locked year keeps what it was lodged with.
  const locked = day => isLockedDay(data, day), putRight = changes.filter(([before, after]) => after.status !== 'CANCELLED' && after.date <= today && !locked(before.date) && !locked(after.date));
  const trips = putRight.flatMap(([before, after]) => data.trips.filter(t => t.bookingId === before.id && !locked(t.date)).map(t => [t, followingTrip(t, before, after)])).filter(isChanged).map(([, now]) => now);
  const hours = putRight.flatMap(([before, after]) => data.homeHours.filter(h => h.bookingId === before.id && h.minutes > 0 && !locked(h.date))
    .map(h => [h, { ...h, date: h.date === before.date ? after.date : h.date, minutes: h.minutes === playingMinutes(before) ? playingMinutes(after) : h.minutes }])).filter(isChanged).map(([, now]) => now);
  return {
    invoices, contracts, dates, travel, prices, forms, trips, hours, madeOut: [...madeOut.keys()], client: changed.client([...madeOut.values()][0])?.name ?? '',
    size: distinct([...invoices.map(i => i.id), ...forms.map(f => f.invoice.id), ...madeOut.keys()]).length + contracts.length + trips.length + hours.length,
  };
}
/** Open quotes and invoices that were made out to the client a booking had. One that has been paid towards stays with whoever paid. */
function toNewClient(data, before, changes) {
  const after = new Map(changes.map(([old, now]) => [old.id, now])), to = after.get(before.id);
  if (!before.clientId || !to.clientId || before.clientId === to.clientId || to.status === 'CANCELLED') return [];
  return data.invoicesCovering(before.id).filter(i => i.clientId === before.clientId && (i.status === 'DRAFT' || i.status === 'SENT') && !data.paymentsOf(i.id).length &&
    data.bookingsFor(i).every(b => (after.get(b.id) ?? b).clientId === to.clientId)).map(i => i.id);
}
/** [balances], and open quotes and invoices with the call time, sound check or sets of a booking whose time changed. */
function movedTimes(data, changes, balances, today) {
  const moved = changes.filter(([, after]) => after.status !== 'CANCELLED').flatMap(([before, after]) => data.invoicesFor(before.id)
    .filter(i => (i.status === 'DRAFT' || i.status === 'SENT') && (i.kind === 'QUOTE' || summarise(data, i, today).owingCents > 0))
    .map(i => balances.find(b => b.id === i.id) ?? i).map(i => [i, followingTimes(i, before, after)]).filter(([old, now]) => timesInSentence(old) !== timesInSentence(now)).map(([, now]) => now));
  return [...balances.filter(b => !moved.some(i => i.id === b.id)), ...moved];
}
/** Invoices for several bookings, such as a term of lessons, that print the day of one that moved. */
function movedDates(data, changes) {
  const moved = new Map(changes.filter(([before, after]) => before.date !== after.date && after.status !== 'CANCELLED').map(([before, after]) => [before.id, after]));
  if (!moved.size) return [];
  const changed = data.with({ bookings: data.bookings.map(b => moved.get(b.id) ?? b) });
  return data.invoices.filter(i => (i.status === 'DRAFT' || i.status === 'SENT') && data.bookingsOn(i.id).some(b => moved.has(b.id))).flatMap(invoice => {
    const old = invoiceFormFor(data, invoice);
    // Travel stays as it is, even if this takes another drive.
    const withItemsIn = records => {
      const now = withBookings(records, old, records.bookingsOn(invoice.id)).lines.filter(l => l.kind !== 'TRAVEL'), same = (a, b) => a.key === b.key || (a.group && a.group === b.group);
      return { ...old, lines: [...old.lines.map(l => (l.kind === 'TRAVEL' ? l : now.find(n => same(n, l)))).filter(Boolean), ...now.filter(n => !old.lines.some(l => same(n, l)))] };
    };
    // The harpist may have written the days their own way, and then they are left alone.
    if (!sameLines(withItemsIn(data), old)) return [];
    // Only the days may change this way, never what the client pays.
    const form = withItemsIn(changed);
    return !sameLines(form, old) && formTotal(form) === formTotal(old) ? [form] : [];
  });
}
/**
 * Open quotes and invoices that charge for the distance a booking had, such as before a wedding moved to
 * another venue. A travel fee in the harpist's own words is left alone, and so is what has been paid for.
 */
function movedTravel(data, changes, due, dates, today) {
  const after = new Map(changes.filter(([before, after]) => before.returnKmTenths !== after.returnKmTenths && after.status !== 'CANCELLED').map(([before, after]) => [before.id, after]));
  return openFor(data, after, today).map(invoice => {
    const covered = data.bookingsFor(invoice), now = covered.map(b => after.get(b.id) ?? b), form = dates.find(f => f.invoice.id === invoice.id) ?? invoiceFormFor(data, due.get(invoice.id) ?? invoice);
    return WAYS_TO_COUNT_KM.reduce((found, way) => found ?? withTravel(form, way(covered), way(now)), null);
  }).filter(Boolean);
}
/** Quotes and invoices for these bookings that can still change what they charge. */
const openFor = (data, bookings, today) => distinct([...bookings.keys()].flatMap(id => data.invoicesCovering(id)))
  .filter(i => (i.status === 'DRAFT' || i.status === 'SENT') && (i.kind === 'QUOTE' || summarise(data, i, today).owingCents > 0));
/**
 * Open quotes and invoices that charge for the harp, the package or the PA that a booking had. A fee that was
 * only typed on the booking changes nothing here: they start with it, and go by their own lines from then on.
 */
function movedPrices(data, changes, due, soFar, today) {
  const after = new Map(changes.filter(([before, after]) => ['harp', 'packageId', 'paCents'].some(c => before[c] !== after[c]) && after.status !== 'CANCELLED').map(([before, after]) => [before.id, after]));
  return openFor(data, after, today).map(invoice => {
    const covered = data.bookingsFor(invoice), form = soFar.findLast(f => f.invoice.id === invoice.id) ?? invoiceFormFor(data, due.get(invoice.id) ?? invoice);
    return withPrices(data, form, covered, covered.map(b => after.get(b.id) ?? b));
  }).filter(Boolean);
}
/** "Ceremony, lever harp ($500.00) and PA system ($150.00)" */
const named = lines => asSentence(lines.map(l => firstLine(l.description) + (l.unitCents === 0 ? '' : ` (${l.quantity > 1 ? `${l.quantity} × ` : ''}${asMoney(l.unitCents)})`)));
/**
 * Invoices whose balance keeps its place beside the day of the booking, such as on the day or a week
 * before. Payment counted from the invoice date has nothing to do with the booking, so it stays.
 */
function movedBalances(data, before, after, today) {
  if (before.date === after.date) return [];
  return data.invoicesFor(before.id).flatMap(invoice => {
    if (invoice.kind !== 'INVOICE' || (invoice.status !== 'DRAFT' && invoice.status !== 'SENT') || summarise(data, invoice, today).owingCents <= 0) return [];
    if (invoice.depositCents === 0 && invoice.dueDate !== before.date) return [];
    const dueDate = Math.max(invoice.dueDate + after.date - before.date, today), deposit = invoice.depositDueDate;
    if (dueDate === invoice.dueDate || dueDate < invoice.issueDate) return [];
    if (deposit === null || deposit < dueDate) return [{ ...invoice, dueDate }];
    // Too soon for the usual wait, so the deposit is due at once, as it is on a new invoice.
    return invoice.issueDate < dueDate ? [{ ...invoice, dueDate, depositDueDate: invoice.issueDate }] : [];
  });
}
/** Says what following on would do, for asking first. */
export function describeFollowOn(data, change) {
  const madeOut = change.madeOut.map(id => data.invoice(id)).filter(Boolean).map(i => [i.id, `${i.number} would be made out to ${change.client} instead of ${data.client(i.clientId)?.name}.`]);
  const balances = change.invoices.filter(i => i.dueDate !== data.invoice(i.id)?.dueDate).map(now => {
    const old = data.invoice(now.id) ?? now;
    return [now.id, `The ${now.depositCents > 0 ? `balance of ${now.number}` : `payment for ${now.number}`} would be due on ${asLongDate(now.dueDate)} instead of ${asLongDate(old.dueDate)}.` +
      (now.depositDueDate !== null && now.depositDueDate !== old.depositDueDate ? ` The deposit would be due on ${asLongDate(now.depositDueDate)}.` : '')];
  });
  const times = change.invoices.filter(i => timesInSentence(i) !== timesInSentence(data.invoice(i.id) ?? i)).map(i => [i.id, `The times on ${i.number} would move with it: ${timesInSentence(i)}.`]);
  const dates = change.dates.map(({ invoice }) => [invoice.id, `${invoice.number} lists the days it’s for, so it would get the new date.`]);
  const travel = change.travel.map(form => {
    const { id, number } = form.invoice, total = formTotal(form), fee = sum(form.lines.filter(l => l.kind === 'TRAVEL'), l => l.quantity * l.cents), was = fee + totalOf(data.linesOf(id)) - total;
    return [id, `${fee === 0 ? `The ${asMoney(was)} for travel would come off ${number}` : `Travel on ${number} would be ${asMoney(fee)} instead of ${asMoney(was)}`}, which makes it ${asMoney(total)} altogether.`];
  });
  const prices = change.prices.map(form => {
    const { id, number } = form.invoice, before = [...change.dates, ...change.travel].findLast(f => f.invoice.id === id) ?? invoiceFormFor(data, data.invoice(id));
    const without = (lines, others) => { const known = new Set(others.map(l => JSON.stringify(l))); return lines.filter(l => !known.has(JSON.stringify(l))); };
    const gone = without(savedLines(before), savedLines(form)), added = without(savedLines(form), savedLines(before)), deposit = savedInvoice(form).depositCents;
    const lines = !gone.length ? `would have ${named(added)} as well` : !added.length ? `would no longer have ${named(gone)}` : `would have ${named(added)} instead of ${named(gone)}`;
    return [id, `${number} ${lines}, which makes it ${asMoney(formTotal(form))} altogether.${deposit === savedInvoice(before).depositCents ? '' : ` The deposit would be ${asMoney(deposit)}.`}`];
  });
  const documents = [...madeOut, ...balances, ...times, ...dates, ...travel, ...prices], last = new Map(documents.map(([id], at) => [id, at]));
  const n = change.contracts.length, contracts = !n ? [] : [n === 1 ? 'The contract isn’t signed yet, so it can still get the new details.' : `${n} contracts aren’t signed yet, so they can still get the new details.`];
  const changes = (list, old, one, parts, many) => (!list.length ? [] : list.length > 1 ? [`${list.length} ${many} would change to match.`] : [`${one} would change to ${parts(list[0], old.find(o => o.id === list[0].id)).filter(Boolean).join(', ')}.`]);
  const trips = changes(change.trips, data.trips, 'The drive in your trip log', (now, old) => [now.date !== old.date && asLongDate(now.date), now.toPlace !== old.toPlace && now.toPlace, now.kmTenths !== old.kmTenths && asKm(now.kmTenths)], 'drives in your trip log');
  const hours = changes(change.hours, data.homeHours, 'The time in your hours at home', (now, old) => [now.date !== old.date && asLongDate(now.date), now.minutes !== old.minutes && asDuration(now.minutes)], 'lessons in your hours at home');
  // Once for each, however much of it changes.
  return [...documents.map(([id, text], at) => (last.get(id) === at && data.invoice(id)?.status === 'SENT' ? `${text} You’ve already sent it, so send it again afterwards.` : text)), ...contracts, ...trips, ...hours];
}

const ORDER = ['OWED', 'SHARED', 'DRAFT', 'QUOTE', 'CONTRACT', 'PAID'];
/** Whether an invoice or quote for several bookings still has one that is going ahead. If it doesn't, the whole invoice is what to settle. */
const coversOthers = (data, invoiceId) => data.bookingsOn(invoiceId).some(isActive);
/** What is left once a booking is called off, in the order to deal with it. What was paid comes last, since keeping it means doing nothing. */
export function toSettle(data, booking, today) {
  if (booking.status !== 'CANCELLED') return [];
  const documents = data.invoicesCovering(booking.id).map(i => summarise(data, i, today));
  const steps = documents.flatMap(document => {
    const { invoice } = document, open = invoice.status === 'DRAFT' || invoice.status === 'SENT';
    const what = coversOthers(data, invoice.id) ? open && 'SHARED' : invoice.kind === 'QUOTE' ? invoice.status === 'SENT' && 'QUOTE' : invoice.status === 'DRAFT' ? 'DRAFT' : document.nextDue && 'OWED';
    return what ? [{ what, document }] : [];
  });
  // One for several evenings still stands while any of them is going ahead.
  const signed = data.contractsFor(booking.id).filter(c => c.status === 'SIGNED' && !bookingsUnder(data, c).some(isActive)).map(contract => ({ what: 'CONTRACT', contract }));
  const paid = documents.filter(d => d.paidCents > 0 && !coversOthers(data, d.invoice.id)).map(document => ({ what: 'PAID', document }));
  return sorted([...steps, ...signed, ...paid], s => ORDER.indexOf(s.what));
}
/** Bookings in some time off that were cancelled while an invoice still charges for them, each with those invoices. */
export const stillInvoiced = (data, off, today) => data.bookings.filter(b => b.date >= off.firstDay && b.date <= off.lastDay).map(booking => ({
  booking, invoices: distinct(toSettle(data, booking, today).map(s => s.document?.invoice).filter(i => i && i.kind === 'INVOICE' && i.status !== 'VOID')),
})).filter(s => s.invoices.length);

/**
 * Keeps an invoice or quote for only the bookings that are going ahead. A contract for all of them goes
 * on for the rest: unsigned it gets the new dates and fee, and signed it keeps its words.
 */
export function takeCancelledOff(data, document) {
  const covered = data.bookingsOn(document.id), off = covered.filter(b => !isActive(b)), on = covered.filter(isActive), gone = new Set(off.map(b => b.id)), form = onlyFor(data, document, on);
  // The contracts were written while they were all going ahead.
  const before = data.with({ bookings: data.bookings.map(b => (gone.has(b.id) ? { ...b, status: 'CONFIRMED' } : b)) });
  const after = data.with({
    invoices: data.invoices.map(i => (i.id === document.id ? savedInvoice(form) : i)),
    invoiceLines: [...data.invoiceLines.filter(l => l.invoiceId !== document.id), ...savedLines(form).map((l, position) => ({ ...l, id: `new ${position}`, invoiceId: document.id, position }))],
    invoiceBookings: data.invoiceBookings.filter(l => !(l.invoiceId === document.id && gone.has(l.bookingId))),
  });
  const contracts = distinct([...off, ...on].flatMap(b => contractsCovering(before, b.id))).filter(c => c.status !== 'CANCELLED').flatMap(contract => {
    const under = new Set(bookingsUnder(before, contract).map(b => b.id)), left = on.find(b => under.has(b.id));
    if (!left) return [];
    const kept = gone.has(contract.bookingId) ? { ...contract, bookingId: left.id } : contract, now = refilled(after, kept, before, contract.bookingId) ?? kept;
    return now === contract ? [] : [now];
  });
  return { form, contracts };
}

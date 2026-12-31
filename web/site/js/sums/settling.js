/*
 * What has to follow when a booking moves or is called off: money, quotes and contracts written for
 * it. The same as feature/bookings/{FollowOn,Cancelling}.kt on the phone. Nothing is voided, refunded
 * or closed by itself, because only the harpist knows what was agreed.
 */
import { contactOf, payerOf } from '../data.js';
import { asDuration, asKm, asLongDate, asMoney, distinct, sorted, sum } from '../formats.js';
import { WAYS_TO_COUNT_KM, formTotal, invoiceFormFor, onlyFor, savedInvoice, savedLines, summarise, totalOf, withBookings, withTravel } from './billing.js';
import { followingTimes, timesInSentence } from './calls.js';
import { bookingsUnder, contractsCovering, refilled } from './contracts.js';
import { followingTrip } from './expenses.js';
import { UNSAVED_CLIENT, UNSAVED_PAYER, isActive, playingMinutes } from './planning.js';
import { isLockedDay } from './tax.js';

const sameLines = (a, b) => JSON.stringify(savedLines(a)) === JSON.stringify(savedLines(b));

const isChanged = ([before, after]) => JSON.stringify(before) !== JSON.stringify(after);

/**
 * What should follow changes to bookings, given as [before, after] pairs: balances due around the day
 * and the times on the day, contracts nobody has signed, invoices for several bookings with dates on
 * them, and travel fees for another distance. Each is as it would be saved, the travel fees last, as they have the other changes
 * in them too. [trips] and [hours] were logged for a booking that has happened, before it was put
 * right. [madeOut] is who a quote or an invoice, by id, goes to from now on. With a [newClient] or a
 * [newPayer], the bookings after have UNSAVED_CLIENT or UNSAVED_PAYER.
 */
export function followOn(data, changes, today, newClient = null, newPayer = null) {
  const ahead = changes.filter(([, after]) => after.date >= today && after.status !== 'CANCELLED'), moved = new Map(ahead.map(([before, after]) => [before.id, after]));
  const madeOut = new Map(changes.flatMap(([before]) => toNewClient(data, before, changes)));
  const invoices = movedTimes(data, changes, ahead.flatMap(([before, after]) => movedBalances(data, before, after, today)), today), due = new Map(invoices.map(i => [i.id, i]));
  const dates = movedDates(data, changes), travel = movedTravel(data, changes, due, dates, today), charged = new Set(travel.map(f => f.invoice.id));
  const unsaved = [newClient && { ...newClient, id: UNSAVED_CLIENT }, newPayer && { ...newPayer, id: UNSAVED_PAYER }].filter(Boolean);
  const changed = data.with({ clients: [...data.clients, ...unsaved], bookings: data.bookings.map(b => moved.get(b.id) ?? b), invoices: data.invoices.map(i => { const now = due.get(i.id) ?? i; return madeOut.has(i.id) ? { ...now, clientId: madeOut.get(i.id) } : now; }),
    // A contract gives the fee, and that includes travel.
    invoiceLines: [...data.invoiceLines.filter(l => !charged.has(l.invoiceId)), ...travel.flatMap(f => savedLines(f).map((l, position) => ({ ...l, id: `new ${position}`, invoiceId: f.invoice.id, position })))] });
  const contracts = distinct(ahead.flatMap(([before]) => contractsCovering(data, before.id))).map(c => {
    const under = bookingsUnder(data, c), place = BOOKER_FIRST.find(at => under.every(b => at(b) === c.clientId)), to = place ? distinct(under.map(b => place(changed.booking(b.id)))) : [];
    return refilled(changed, c, data, undefined, to.length === 1 && to[0] ? to[0] : undefined);
  }).filter(Boolean);
  // Bookings that have happened, so a drive or some hours may have been logged for them. A locked year keeps what it was lodged with.
  const locked = day => isLockedDay(data, day), putRight = changes.filter(([before, after]) => after.status !== 'CANCELLED' && after.date <= today && !locked(before.date) && !locked(after.date));
  const trips = putRight.flatMap(([before, after]) => data.trips.filter(t => t.bookingId === before.id && !locked(t.date)).map(t => [t, followingTrip(t, before, after)])).filter(isChanged).map(([, now]) => now);
  const hours = putRight.flatMap(([before, after]) => data.homeHours.filter(h => h.bookingId === before.id && h.minutes > 0 && !locked(h.date))
    .map(h => [h, { ...h, date: h.date === before.date ? after.date : h.date, minutes: h.minutes === playingMinutes(before) ? playingMinutes(after) : h.minutes }])).filter(isChanged).map(([, now]) => now);
  return {
    invoices, contracts, dates, travel, trips, hours, madeOut: new Map([...madeOut].map(([id, to]) => [id, changed.client(to)]).filter(([, to]) => to)),
    size: distinct([...invoices.map(i => i.id), ...[...dates, ...travel].map(f => f.invoice.id), ...madeOut.keys()]).length + contracts.length + trips.length + hours.length,
  };
}
/** The places that a client can have on a booking, in the order to look for whoever a quote or a contract is for. For an invoice it's the other way round. */
const BOOKER_FIRST = [contactOf, payerOf], PAYER_FIRST = [payerOf, contactOf];
/**
 * Open quotes and invoices, by id, that were made out to someone who had a place on a booking, and who has that
 * place now: whoever booked, or whoever the invoice goes to. One that has been paid towards stays with whoever paid.
 */
function toNewClient(data, before, changes) {
  const after = new Map(changes.map(([old, now]) => [old.id, now])), now = after.get(before.id);
  if (now.status === 'CANCELLED') return [];
  return data.invoicesCovering(before.id).filter(i => (i.status === 'DRAFT' || i.status === 'SENT') && !data.paymentsOf(i.id).length).flatMap(document => {
    const place = (document.kind === 'QUOTE' ? BOOKER_FIRST : PAYER_FIRST).find(at => at(before) === document.clientId), to = place?.(now);
    return to && to !== document.clientId && data.bookingsFor(document).every(b => place(after.get(b.id) ?? b) === to) ? [[document.id, to]] : [];
  });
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
  return distinct([...after.keys()].flatMap(id => data.invoicesCovering(id)))
    .filter(i => (i.status === 'DRAFT' || i.status === 'SENT') && (i.kind === 'QUOTE' || summarise(data, i, today).owingCents > 0))
    .map(invoice => {
      const covered = data.bookingsFor(invoice), now = covered.map(b => after.get(b.id) ?? b), form = dates.find(f => f.invoice.id === invoice.id) ?? invoiceFormFor(data, due.get(invoice.id) ?? invoice);
      return WAYS_TO_COUNT_KM.reduce((found, way) => found ?? withTravel(form, way(covered), way(now)), null);
    }).filter(Boolean);
}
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
  const madeOut = [...change.madeOut].map(([id, to]) => [data.invoice(id), to]).filter(([i]) => i).map(([i, to]) => [i.id, `${i.number} would be made out to ${to.name.trim()} instead of ${data.client(i.clientId)?.name}.`]);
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
  const documents = [...madeOut, ...balances, ...times, ...dates, ...travel], last = new Map(documents.map(([id], at) => [id, at]));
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

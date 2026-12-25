/*
 * What has to follow when a booking moves or is called off: money, quotes and contracts written for
 * it. The same as feature/bookings/{FollowOn,Cancelling}.kt on the phone. Nothing is voided, refunded
 * or closed by itself, because only the harpist knows what was agreed.
 */
import { asLongDate, distinct, sorted } from '../formats.js';
import { formTotal, invoiceFormFor, onlyFor, savedInvoice, savedLines, summarise, withBookings } from './billing.js';
import { bookingsUnder, contractsCovering, refilled } from './contracts.js';
import { isActive } from './planning.js';

const sameLines = (a, b) => JSON.stringify(savedLines(a)) === JSON.stringify(savedLines(b));

/** The client of a booking whose new client isn't saved yet. */
export const UNSAVED_CLIENT = 'unsaved';

/**
 * What should follow changes to bookings, given as [before, after] pairs: balances due around the day,
 * contracts nobody has signed, and invoices for several bookings with dates on them. Each is as it
 * would be saved. [madeOut] are quotes and invoices, by id, that go to the booking's new client, who
 * is called [client]. With a [newClient], the bookings after have UNSAVED_CLIENT.
 */
export function followOn(data, changes, today, newClient = null) {
  const ahead = changes.filter(([, after]) => after.date >= today && after.status !== 'CANCELLED'), moved = new Map(ahead.map(([before, after]) => [before.id, after]));
  const madeOut = new Map(changes.flatMap(([before, after]) => toNewClient(data, before, changes).map(id => [id, after.clientId])));
  const invoices = ahead.flatMap(([before, after]) => movedBalances(data, before, after, today)), due = new Map(invoices.map(i => [i.id, i]));
  const changed = data.with({ clients: newClient ? [...data.clients, { ...newClient, id: UNSAVED_CLIENT }] : data.clients, bookings: data.bookings.map(b => moved.get(b.id) ?? b), invoices: data.invoices.map(i => { const now = due.get(i.id) ?? i; return madeOut.has(i.id) ? { ...now, clientId: madeOut.get(i.id) } : now; }) });
  const contracts = distinct(ahead.flatMap(([before]) => contractsCovering(data, before.id))).map(c => {
    const under = bookingsUnder(data, c), to = distinct(under.map(b => changed.booking(b.id)?.clientId));
    return refilled(changed, c, data, undefined, to.length === 1 && to[0] && under.every(b => b.clientId === c.clientId) ? to[0] : undefined);
  }).filter(Boolean);
  const dates = movedDates(data, changes);
  return {
    invoices, contracts, dates, madeOut: [...madeOut.keys()], client: changed.client([...madeOut.values()][0])?.name ?? '',
    size: distinct([...invoices.map(i => i.id), ...dates.map(f => f.invoice.id), ...madeOut.keys()]).length + contracts.length,
  };
}
/** Open quotes and invoices that were made out to the client a booking had. One that has been paid towards stays with whoever paid. */
function toNewClient(data, before, changes) {
  const after = new Map(changes.map(([old, now]) => [old.id, now])), to = after.get(before.id);
  if (!before.clientId || !to.clientId || before.clientId === to.clientId || to.status === 'CANCELLED') return [];
  return data.invoicesCovering(before.id).filter(i => i.clientId === before.clientId && (i.status === 'DRAFT' || i.status === 'SENT') && !data.paymentsOf(i.id).length &&
    data.bookingsFor(i).every(b => (after.get(b.id) ?? b).clientId === to.clientId)).map(i => i.id);
}
/** Invoices for several bookings, such as a term of lessons, that print the day of one that moved. */
function movedDates(data, changes) {
  const moved = new Map(changes.filter(([before, after]) => before.date !== after.date && after.status !== 'CANCELLED').map(([before, after]) => [before.id, after]));
  if (!moved.size) return [];
  const changed = data.with({ bookings: data.bookings.map(b => moved.get(b.id) ?? b) });
  return data.invoices.filter(i => (i.status === 'DRAFT' || i.status === 'SENT') && data.bookingsOn(i.id).some(b => moved.has(b.id))).flatMap(invoice => {
    const old = invoiceFormFor(data, invoice);
    // The harpist may have written the days their own way, and then they are left alone.
    if (!sameLines(withBookings(data, old, data.bookingsOn(invoice.id)), old)) return [];
    const form = withBookings(changed, old, changed.bookingsOn(invoice.id));
    // Only the days may change this way, never what the client pays.
    return !sameLines(form, old) && formTotal(form) === formTotal(old) ? [form] : [];
  });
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
  const sent = ' You’ve already sent it, so send it again afterwards.';
  const balances = change.invoices.map(now => {
    const old = data.invoice(now.id) ?? now;
    return `The ${now.depositCents > 0 ? `balance of ${now.number}` : `payment for ${now.number}`} would be due on ${asLongDate(now.dueDate)} instead of ${asLongDate(old.dueDate)}.` +
      (now.depositDueDate !== null && now.depositDueDate !== old.depositDueDate ? ` The deposit would be due on ${asLongDate(now.depositDueDate)}.` : '') + (old.status === 'SENT' ? sent : '');
  });
  const dates = change.dates.map(({ invoice }) => `${invoice.number} lists the days it’s for, so it would get the new date.${invoice.status === 'SENT' ? sent : ''}`);
  const n = change.contracts.length, contracts = !n ? [] : [n === 1 ? 'The contract isn’t signed yet, so it can still get the new details.' : `${n} contracts aren’t signed yet, so they can still get the new details.`];
  const madeOut = change.madeOut.map(id => data.invoice(id)).filter(Boolean).map(i => {
    const again = i.status === 'SENT' && !change.invoices.some(o => o.id === i.id) && !change.dates.some(f => f.invoice.id === i.id);
    return `${i.number} would be made out to ${change.client} instead of ${data.client(i.clientId)?.name}.${again ? sent : ''}`;
  });
  return [...madeOut, ...balances, ...dates, ...contracts];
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

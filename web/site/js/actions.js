/*
 * Changes that touch more than one record, the same as the save functions on the phone in
 * data/Daos.kt and feature/. Each is given the [step] from Store.change, so all of it is kept or none.
 * [data] is how everything was when the change was asked for.
 */
import { asShortDate, distinct } from './formats.js';
import { CREDIT_METHOD, creditToMove, documentNumber, invoiceFromQuote, invoiceMadeFrom, otherHalf, savedInvoice, savedLines, stillOn } from './sums/billing.js';
import { bookingsUnder } from './sums/contracts.js';
import { keptAs, keptFrom } from './sums/kept-fees.js';
import { UNSAVED_CLIENT, UNSAVED_PAYER, bookingsFrom, laterInRun, toRemember, trimmedBooking, withSameChange } from './sums/planning.js';
import { genreName, gigKindName, ownWords } from './words.js';
import { newId } from './crypt.js';

const saveSettings = (step, changes) => step.put('settings', { id: 1, ...changes });
export const trimmed = (row, ...columns) => ({ ...row, ...Object.fromEntries(columns.map(c => [c, row[c].trim()])) });
/** Everything about a client but their name, which is all that a new one has to have. */
export const NO_DETAILS = { greetingName: '', phone: '', email: '', address: '', notes: '', businessName: '', abn: '', invoiceEmail: '', invoiceAddress: '' };
export const trimmedClient = client => trimmed({ ...NO_DETAILS, ...client }, 'name', ...Object.keys(NO_DETAILS));

// Bookings

/** A new one also gets its own copy of the packing list, except a lesson with no travel, which has nothing to pack for. */
function addBooking(step, data, booking, today) {
  const id = step.put('bookings', { ...booking, id: undefined, addedOn: today });
  if (booking.type === 'LESSON' && booking.travelMinutes === 0) return id;
  const labels = data.settings.packingTemplate.split('\n').map(l => l.trim()).filter(Boolean);
  labels.forEach((label, position) => step.put('packing_items', { bookingId: id, label, packed: 0, position }));
  return id;
}
function remember(step, before, after, today) {
  const told = toRemember(before, after, today);
  // The first one is kept, because that is still what the client knows after a second change.
  if (told && !step.get('untold_changes', told.bookingId)) step.put('untold_changes', told);
}
/** Saves the form, with any new clients or student in it, and brings the rest of its run and its paperwork along if asked. */
export function saveBooking(step, data, form, today, { wholeRun = false, follow = null } = {}) {
  follow?.invoices.forEach(i => step.put('invoices', i));
  if (follow) [...follow.dates, ...follow.travel].forEach(f => saveInvoice(step, data, f));
  const clientId = form.newClient ? step.put('clients', trimmedClient(form.newClient)) : form.booking.clientId;
  const payerId = form.newPayer ? step.put('clients', trimmedClient(form.newPayer)) : form.booking.invoiceClientId ?? null, saved = id => (id === UNSAVED_CLIENT ? clientId : id === UNSAVED_PAYER ? payerId : id);
  follow?.contracts.forEach(c => step.put('contracts', { ...c, clientId: saved(c.clientId) }));
  follow?.madeOut.forEach((to, id) => step.put('invoices', { id, clientId: saved(to.id) }));
  follow?.trips.forEach(t => step.put('trips', t));
  follow?.hours.forEach(h => step.put('home_hours', h));
  const lesson = form.booking.type === 'LESSON';
  const studentId = !lesson ? null : form.newStudent !== null && clientId ? step.put('students', { clientId, name: form.newStudent.trim() }) : form.booking.studentId;
  // Never the same one twice, or the invoice would stay with them when somebody else turns out to have booked.
  const booking = { ...trimmedBooking(form.booking), clientId, invoiceClientId: payerId === clientId ? null : payerId, studentId };
  if (booking.id) {
    const before = data.booking(booking.id), later = wholeRun ? laterInRun(data.bookings, before).map(b => [b, withSameChange(b, before, booking)]) : [];
    for (const [old, now] of [...later, [before, booking]]) { step.put('bookings', now); remember(step, old, now, today); }
    return booking.id;
  }
  const all = bookingsFrom({ ...form, booking }, data.timeOff), seriesId = booking.seriesId ?? (all.length > 1 ? newId() : null);
  return all.map(b => addBooking(step, data, { ...b, seriesId }, today))[0];
}
export function cancelBookings(step, bookings, today) {
  for (const before of bookings) {
    const after = { ...before, status: 'CANCELLED' };
    step.put('bookings', after);
    remember(step, before, after, today);
  }
}

// Types of booking and genres of music. One that was added on the phone and here is there twice, and both are changed.

const typesCalled = (step, name) => step.all('own_booking_types').filter(t => t.name.trim().toLowerCase() === name.trim().toLowerCase());
export const addBookingType = (step, name) => step.put('own_booking_types', { name, position: nextPlace(step.all('own_booking_types')) });
export const renameBookingType = (step, old, name) => typesCalled(step, old).forEach(t => step.put('own_booking_types', { id: t.id, name }));
export const deleteBookingType = (step, name) => typesCalled(step, name).forEach(t => step.remove('own_booking_types', t.id));
const genresCalled = (step, name) => step.all('own_genres').filter(g => genreName(g.name).toLowerCase() === name.toLowerCase());
export const addGenre = (step, name) => step.put('own_genres', { name, position: nextPlace(step.all('own_genres')) });
export const renameGenre = (step, old, name) => genresCalled(step, old).forEach(g => step.put('own_genres', { id: g.id, name }));
export const deleteGenre = (step, name) => genresCalled(step, name).forEach(g => step.remove('own_genres', g.id));

// Quotes and invoices

/** Saves a quote or invoice with all its [lines] and the bookings it is for. A new one without a number is given the next. */
export function saveDocument(step, data, { invoice, lines }, bookingIds) {
  if (!invoice.id && !invoice.number) {
    const settings = step.get('settings', '1') ?? data.settings, column = invoice.kind === 'QUOTE' ? 'nextQuoteNumber' : 'nextInvoiceNumber';
    const used = new Set(step.all('invoices').map(i => i.number));
    let next = settings[column];
    while (used.has(documentNumber(invoice.kind, next))) next++;
    invoice = { ...invoice, number: documentNumber(invoice.kind, next) };
    saveSettings(step, { [column]: next + 1 });
  }
  const id = step.put('invoices', invoice);
  for (const table of ['invoice_lines', 'invoice_bookings']) step.all(table).filter(l => l.invoiceId === id).forEach(l => step.remove(table, l.id));
  lines.forEach((line, position) => step.put('invoice_lines', { ...line, id: undefined, invoiceId: id, position }));
  distinct(bookingIds).forEach(bookingId => step.put('invoice_bookings', { invoiceId: id, bookingId }));
  return id;
}
/** The same for one that was filled in on a form. */
export function saveInvoice(step, data, form) {
  const invoice = savedInvoice(form);
  // What was kept from its payments names it.
  if (invoice.id && invoice.number !== data.invoice(invoice.id)?.number) for (const payment of data.paymentsOf(invoice.id)) {
    for (const expense of keptFrom(data, payment)) step.put('expenses', { id: expense.id, notes: keptAs(expense.notes, payment.amountCents, invoice.number) });
  }
  return saveDocument(step, data, { invoice, lines: savedLines(form) }, form.covers);
}
/** For drafts and quotes. An invoice that was sent is a tax record, so it is made void instead. */
export function deleteInvoice(step, invoice) {
  // A draft can have credit put towards it, which goes back to the invoice it came from.
  step.all('payments').filter(p => p.creditInvoiceId === invoice.id || (p.invoiceId === invoice.id && p.creditInvoiceId !== null)).forEach(p => step.remove('payments', p.id));
  step.remove('invoices', invoice.id);
}
/** Marks a quote accepted, confirms its enquiries, and drafts the invoice. Returns the invoice's id. */
export function acceptQuote(step, data, quote, today) {
  const made = invoiceMadeFrom(data, quote);
  if (made) return made.id;
  step.put('invoices', { ...quote, status: 'ACCEPTED' });
  data.bookingsFor(quote).filter(b => b.status === 'ENQUIRY').forEach(b => step.put('bookings', { ...b, status: 'CONFIRMED' }));
  const on = stillOn(data, quote);
  return saveDocument(step, data, invoiceFromQuote(data, quote, today, on.length < data.bookingsOn(quote.id).length ? on : null), on.map(b => b.id));
}
/** Puts what is over on one invoice towards another, as a payment on each. */
export function useCredit(step, data, from, to, today) {
  const cents = from.id === to.id || from.clientId !== to.clientId ? 0 : creditToMove(data, from, to);
  if (cents <= 0) return;
  step.put('payments', { invoiceId: from.id, date: today, amountCents: -cents, method: CREDIT_METHOD, creditInvoiceId: to.id });
  step.put('payments', { invoiceId: to.id, date: today, amountCents: cents, method: CREDIT_METHOD, creditInvoiceId: from.id });
}
export function deletePayment(step, data, payment) {
  const other = payment.creditInvoiceId !== null && otherHalf(data, payment);
  if (other) step.remove('payments', other.id);
  for (const expense of keptFrom(data, payment)) step.remove('expenses', expense.id);
  step.remove('payments', payment.id);
}
/** [kept] is what someone took out of it. It is new, or already there and then keeps to the day and the amount of its payment. */
export function savePayment(step, payment, kept) {
  for (const expense of kept) step.put('expenses', { ...expense, date: payment.date, notes: keptAs(expense.notes, payment.amountCents, step.get('invoices', payment.invoiceId).number) });
  return step.put('payments', payment);
}

// Contracts

/** Keeps a signed contract, and what it agrees to is then no longer only an enquiry. */
export function signContract(step, data, contract) {
  step.put('contracts', { ...contract, status: 'SIGNED' });
  bookingsUnder(data, contract).filter(b => b.status === 'ENQUIRY').forEach(b => step.put('bookings', { ...b, status: 'CONFIRMED' }));
}

// Music, packing and the rest

/** The next place at the end of a list. */
export const nextPlace = rows => Math.max(-1, ...rows.map(r => r.position)) + 1;
/** Puts rows in the order given. */
export const reorder = (step, table, rows) => rows.forEach((row, position) => { if (row.position !== position && step.get(table, row.id)) step.put(table, { id: row.id, position }); });
export function saveSong(step, data, song) {
  const id = step.put('songs', song);
  // A corrected title also shows on the set lists it is already on.
  if (song.id) data.setListItems.filter(i => i.songId === id && i.title !== song.title).forEach(i => step.put('set_list_items', { id: i.id, title: song.title }));
  return id;
}
/** Logging a job for the first time also means its visit has happened. */
export function saveCare(step, entry) {
  const id = step.put('care_entries', entry);
  if (!entry.id && entry.jobId && step.get('care_jobs', entry.jobId)) step.put('care_jobs', { id: entry.jobId, bookedFor: null });
  return id;
}
export function deleteStudent(step, data, student) {
  // Their lessons stay, without the name.
  data.bookings.filter(b => b.studentId === student.id).forEach(b => step.put('bookings', { id: b.id, studentId: null }));
  step.remove('students', student.id);
}
/** Saves a new gig with its to-do list, and returns its id. A booking that is already in the calendar is left as it is. */
export function addGig(step, { gig, booking }, tasks) {
  const bookingId = booking.id ?? step.put('bookings', { ...booking, title: booking.title.trim() || gigKindName(gig), venue: booking.venue.trim(), address: booking.address.trim() });
  const gigId = step.put('gigs', { ...gig, otherKind: ownWords(gig.kind === 'OTHER', gig.otherKind), bookingId });
  tasks.forEach(task => step.put('gig_tasks', { ...task, gigId }));
  return gigId;
}
/** Saves the musician with their [gear], which is all of it: anything else they had goes. A new one can go straight on a gig. */
export function saveMusician(step, musician, gear, gigId) {
  const id = step.put('musicians', trimmed(musician, 'name', 'instruments', 'phone', 'email', 'notes')), kept = new Set(gear.map(g => g.id));
  step.all('musician_gear').filter(g => g.musicianId === id && !kept.has(g.id)).forEach(g => step.remove('musician_gear', g.id));
  gear.forEach((g, position) => step.put('musician_gear', { ...g, musicianId: id, position }));
  if (gigId && !musician.id) step.put('gig_musicians', { gigId, musicianId: id, booked: 0, demosSentOn: null });
  return id;
}
/** For the notice after deleting a booking. */
export const bookingLabel = (data, booking, today) => `${data.titleOf(booking)}, ${asShortDate(booking.date, today)}`;

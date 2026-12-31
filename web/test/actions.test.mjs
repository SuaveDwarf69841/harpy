import test, { beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import * as actions from '../site/js/actions.js';
import { Data, contactOf, isPaidByAnother, payerOf } from '../site/js/data.js';
import { dayOf, sum } from '../site/js/formats.js';
import { TABLES } from '../site/js/schema.js';
import { editInvoice, goesToAnother, invoiceFormFor, newInvoiceForm, payerFor, summarise } from '../site/js/sums/billing.js';
import { allBookingsOf, canDeleteClient, emailFor, nameAndBusiness, otherClient, worksFor } from '../site/js/sums/clients.js';
import { newContract } from '../site/js/sums/contracts.js';
import { UNSAVED_CLIENT, again, bookingForm, bookingProblem, feeFrom, newBooking, withBookingClient, withBookingPayer, withUnsaved } from '../site/js/sums/planning.js';
import { yearChecks } from '../site/js/sums/tax.js';
import { describeFollowOn, followOn } from '../site/js/sums/settling.js';
import { keptExpense, keptFrom, keptText } from '../site/js/sums/kept-fees.js';
import { GENRES, choiceOf, genreChoices, genreName, genreNames, pastBookingTypes, typeChoices } from '../site/js/words.js';
import { openStore } from './browser.mjs';
import { sample } from './sample.mjs';

// What the website saves, looked at the way its screens then read it.

const today = dayOf(2026, 12, 25);
let store, data;
const look = () => { data = Data.from(store.tables, t => store.one(t)); };
beforeEach(async () => {
  store = await openStore();
  await store.change(step => { for (const [table, row] of sample(today)) step.put(table, row); });
  look();
});
/** Does it, and checks that every number that was kept is one. */
async function act(work) {
  const { result } = await store.change(step => work(step));
  for (const [id, { t, r }] of store.records()) for (const [column, start] of Object.entries(TABLES[t].columns)) {
    if (typeof start === 'number' && !(column in TABLES[t].links) && column !== 'recordId') assert.ok(Number.isFinite(r[column]), `${t} ${id} ${column}: ${r[column]}`);
  }
  look();
  return result;
}
const lines = id => data.linesOf(id).map(l => [l.description, l.quantity, l.unitCents]);

test('an accepted quote becomes an invoice with its prices, deposit and bookings', async () => {
  await act(s => actions.deleteInvoice(s, data.invoice('i4')));
  const about = { kind: 'QUOTE', status: 'SENT', incomeType: 'EVENTS', clientId: 'c3', issueDate: today - 2, dueDate: today + 28, depositCents: 30_000, depositDueDate: null, includesGst: 0, notes: 'Thank you', quoteId: null, bookingId: null };
  const items = [{ description: 'Atrium performance', quantity: 2, unitCents: 60_000 }, { description: 'Discount', quantity: 1, unitCents: -5_000 }];
  const quote = await act(s => actions.saveDocument(s, data, { invoice: about, lines: items }, ['b3', 'b10']));
  assert.equal(data.invoice(quote).number, 'Q-0002');
  const made = await act(s => actions.acceptQuote(s, data, data.invoice(quote), today)), invoice = data.invoice(made);
  assert.equal(data.invoice(quote).status, 'ACCEPTED');
  assert.deepEqual([invoice.kind, invoice.status, invoice.number, invoice.quoteId, invoice.notes], ['INVOICE', 'DRAFT', 'INV-0005', quote, 'Thank you']);
  assert.deepEqual(lines(made), items.map(l => Object.values(l)));
  assert.equal(invoice.depositCents, 30_000);
  assert.deepEqual(data.bookingsOn(made).map(b => b.id).sort(), ['b10', 'b3']);
  assert.equal(summarise(data, invoice, today).totalCents, 115_000);
  assert.equal(data.settings.nextInvoiceNumber, 6);
  // Pressing it again opens the same one.
  assert.equal(await act(s => actions.acceptQuote(s, data, data.invoice(quote), today)), made);
});

test('credit moves between two invoices, and back', async () => {
  await act(s => s.put('payments', { invoiceId: 'i2', date: today, amountCents: 58_000, method: 'Cash', creditInvoiceId: null }));
  await act(s => actions.useCredit(s, data, data.invoice('i2'), data.invoice('i4'), today));
  assert.deepEqual(['i2', 'i4'].map(i => summarise(data, data.invoice(i), today).owingCents), [0, 62_000]);
  await act(s => actions.deletePayment(s, data, data.paymentsOf('i4')[0]));
  assert.deepEqual(['i2', 'i4'].map(i => summarise(data, data.invoice(i), today).owingCents), [-10_000, 72_000]);
  await act(s => actions.useCredit(s, data, data.invoice('i2'), data.invoice('i4'), today));
  await act(s => actions.deleteInvoice(s, data.invoice('i4')));
  assert.equal(data.invoice('i4'), null);
  assert.equal(summarise(data, data.invoice('i2'), today).owingCents, -10_000);
});

test('a commission that was kept from a payment stays with it', async () => {
  const payment = { invoiceId: 'i4', date: today, amountCents: 72_000, method: 'Bank transfer', creditInvoiceId: null }, before = data.expenses.length;
  const id = await act(s => actions.savePayment(s, payment, [keptExpense(data, payment, 10_800, 'COMMISSION', ' Willow Events ')])), saved = data.payments.find(p => p.id === id);
  assert.equal(summarise(data, data.invoice('i4'), today).owingCents, 0);
  assert.equal(keptText(data, saved), '$108.00 kept by Willow Events');
  await act(s => actions.savePayment(s, { ...saved, date: today - 3 }, keptFrom(data, saved)));
  const moved = data.payments.find(p => p.id === id);
  assert.deepEqual(keptFrom(data, moved).map(e => [e.date, e.category, e.amountCents]), [[today - 3, 'MUSICIANS', 10_800]]);
  await act(s => actions.deletePayment(s, data, moved));
  assert.equal(data.expenses.length, before);
});

test('a commission stays with its own payment, whatever else comes in that day or the invoice is called', async () => {
  const pay = (amountCents, kept) => act(s => { const payment = { invoiceId: 'i4', date: today, amountCents, method: 'Bank transfer', creditInvoiceId: null }; return actions.savePayment(s, payment, kept ? [keptExpense(data, payment, kept, 'COMMISSION', 'Willow Events')] : []); });
  const stored = id => data.payments.find(p => p.id === id), kept = id => sum(keptFrom(data, stored(id)), e => e.amountCents);
  const first = await pay(20_000, 3_000), second = await pay(52_000);
  assert.deepEqual([first, second].map(kept), [3_000, 0]);
  await act(s => actions.savePayment(s, { ...stored(first), amountCents: 21_000 }, keptFrom(data, stored(first))));
  assert.deepEqual([first, second].map(kept), [3_000, 0]);

  const expense = keptFrom(data, stored(first))[0];
  await act(s => s.put('expenses', { id: expense.id, notes: `${expense.notes}\nTheir invoice 88` }));
  const form = invoiceFormFor(data, data.invoice('i4'));
  await act(s => actions.saveInvoice(s, data, editInvoice(form, { number: ' W-14 ' })));
  assert.equal(data.invoice('i4').number, 'W-14');
  assert.deepEqual([first, second].map(kept), [3_000, 0]);
  assert.equal(keptFrom(data, stored(first))[0].notes, 'Kept from the payment of $210.00 for W-14\nTheir invoice 88');

  // The way Harpy 1.19 wrote it down.
  await act(s => s.put('expenses', { id: expense.id, notes: 'Kept from the payment for W-14' }));
  assert.equal(kept(first) + kept(second), 3_000);
  for (const id of [first, second]) await act(s => actions.deletePayment(s, data, stored(id)));
});

test('a new booking brings its client, its packing list and the rest of its run', async () => {
  const form = { ...bookingForm(newBooking(data.settings, today + 40, null)), newClient: { name: ' Mia Hart ', phone: '0400 000 009' }, everyWeeks: 1, times: 3 };
  const id = await act(s => actions.saveBooking(s, data, form, today)), booking = data.booking(id), run = data.bookings.filter(b => b.seriesId === booking.seriesId);
  assert.deepEqual([data.client(booking.clientId).name, data.client(booking.clientId).phone], ['Mia Hart', '0400 000 009']);
  assert.deepEqual(run.map(b => b.date - today), [40, 47, 54]);
  assert.ok(run.every(b => b.addedOn === today && data.packingFor(b.id).length > 0));
  await act(s => actions.saveBooking(s, data, { ...bookingForm(booking), booking: { ...booking, startMinute: 600, endMinute: 660, venue: ' The Quarry ' } }, today, { wholeRun: true }));
  assert.deepEqual(data.bookings.filter(b => b.seriesId === booking.seriesId).map(b => [b.date - today, b.startMinute, b.venue]), [[40, 600, 'The Quarry'], [47, 600, 'The Quarry'], [54, 600, 'The Quarry']]);
  await act(s => actions.cancelBookings(s, run.slice(1), today));
  assert.deepEqual(data.bookings.filter(b => b.seriesId === booking.seriesId).map(b => b.status), ['CONFIRMED', 'CANCELLED', 'CANCELLED']);
});

test('a type of booking is added to the list, renamed and deleted, and bookings of it stay as they are', async () => {
  const names = () => typeChoices(data.ownBookingTypes).map(c => c.name), harpys = ['Wedding', 'Event', 'Funeral', 'Lesson'];
  assert.deepEqual([names(), pastBookingTypes(data)], [[...harpys, 'Other'], ['Recording session']]);
  for (const name of ['recording session', 'corporate event']) await act(s => actions.addBookingType(s, name));
  assert.deepEqual([names(), pastBookingTypes(data)], [[...harpys, 'Recording session', 'Corporate event', 'Other'], []]);
  assert.equal(choiceOf(typeChoices(data.ownBookingTypes), data.booking('b10')).words, 'recording session');
  // Added on the phone as well, before it knew.
  await act(s => s.put('own_booking_types', { name: 'Recording session', position: 0 }));
  await act(s => actions.renameBookingType(s, 'recording session', 'studio session'));
  assert.deepEqual([names(), data.ownBookingTypes.length, data.booking('b10').otherType], [[...harpys, 'Studio session', 'Corporate event', 'Other'], 3, 'Recording session']);
  await act(s => actions.deleteBookingType(s, 'Studio session'));
  assert.deepEqual([names(), data.ownBookingTypes.length], [[...harpys, 'Corporate event', 'Other'], 1]);
  // A new one goes to the end, whatever has gone since.
  await act(s => actions.addBookingType(s, 'party'));
  assert.deepEqual(names(), [...harpys, 'Corporate event', 'Party', 'Other']);
});

test('a genre of music is added to the list, renamed and deleted, and bookings keep what was asked for', async () => {
  const own = () => genreChoices(data.ownGenres).slice(GENRES.length), asked = { ...newBooking(data.settings, today + 40, 'c1'), genres: 'Classical\nBossa nova' };
  assert.deepEqual([genreChoices(data.ownGenres), genreName(' bossa  nova '), genreName('R&B'), genreName(' ')], [GENRES, 'Bossa nova', 'R&B', '']);
  for (const name of ['Bossa nova', 'Musicals']) await act(s => actions.addGenre(s, name));
  // Added on the phone as well, before it knew.
  await act(s => s.put('own_genres', { name: 'bossa nova', position: 0 }));
  assert.deepEqual([own(), data.ownGenres.length], [['Bossa nova', 'Musicals'], 3]);
  const id = await act(s => actions.saveBooking(s, data, { ...bookingForm(asked), everyWeeks: 1, times: 2 }, today)), run = () => data.bookings.filter(b => b.seriesId === data.booking(id).seriesId);
  assert.deepEqual(run().map(genreNames), ['Classical, Bossa nova', 'Classical, Bossa nova']);
  await act(s => actions.renameGenre(s, 'Bossa nova', 'Latin'));
  await act(s => actions.deleteGenre(s, 'Musicals'));
  assert.deepEqual([own(), data.ownGenres.length, run().map(genreNames)[0]], [['Latin'], 2, 'Classical, Bossa nova']);
  // The rest of the run follows, and so does the next one with the same details.
  await act(s => actions.saveBooking(s, data, bookingForm({ ...data.booking(id), genres: 'Latin' }), today, { wholeRun: true }));
  assert.deepEqual(run().map(b => b.genres), ['Latin', 'Latin']);
  assert.equal(again(data.bookings, data.booking(id), today).booking.genres, 'Latin');
});

test('a fee goes from an enquiry to its invoice, and to the same booking another day', async () => {
  const fresh = { ...newBooking(data.settings, today + 40, 'c1'), status: 'ENQUIRY', feeCents: 48_000, feeProposed: 1 }, id = await act(s => actions.saveBooking(s, data, bookingForm(fresh), today)), asked = data.booking(id);
  assert.equal(feeFrom(asked), 'Proposed by the client');
  await act(s => actions.saveBooking(s, data, bookingForm({ ...asked, status: 'CONFIRMED', feeCents: 52_000 }), today));
  const booking = data.booking(id), form = newInvoiceForm(data, { bookingId: id }, today), next = again(data.bookings, booking, today).booking;
  assert.deepEqual([booking.feeCents, feeFrom(booking)], [52_000, '']);
  assert.deepEqual(form.lines.map(l => [l.description, l.cents]), [['Wedding, 2 hr', 52_000]]);
  assert.deepEqual([next.feeCents, next.feeProposed], [52_000, 0]);
});

test('a business client is kept without stray spaces, and their invoices go to whoever pays them', async () => {
  const id = await act(s => s.put('clients', actions.trimmedClient({ name: ' Mia Hart ', email: 'mia@example.com', businessName: 'Perth Events ', invoiceEmail: ' accounts@example.com' }))), mia = data.client(id);
  assert.deepEqual([mia.name, mia.businessName, mia.abn, mia.invoiceEmail, mia.invoiceAddress], ['Mia Hart', 'Perth Events', '', 'accounts@example.com', '']);
  assert.deepEqual([emailFor(mia, { kind: 'INVOICE' }), emailFor(mia, { kind: 'QUOTE' }), nameAndBusiness(mia)], ['accounts@example.com', 'mia@example.com', 'Mia Hart, Perth Events']);
  await act(s => s.put('clients', { ...mia, invoiceEmail: '' }));
  assert.equal(emailFor(data.client(id), { kind: 'INVOICE' }), 'mia@example.com');
});

test('only whole words of a business count as its client', () => {
  const business = (name, businessName) => worksFor({ name, businessName });
  assert.deepEqual([business('Sam', 'Samson Events'), business('Sam', 'Sam’s Cafe')], ['Samson Events', 'Sam’s Cafe']);
  assert.deepEqual([business('Sam', 'Events by SAM'), business("O'Brien", "O'Brien & Co"), business('Harbour  View', 'The Harbour-View Hotel'), business(' ', 'Samson Events')], ['', '', '', '']);
});

test('open paperwork goes to the new client of its booking', async () => {
  const id = await act(s => actions.saveBooking(s, data, { ...bookingForm(newBooking(data.settings, today + 40, null)), newClient: { name: 'Mia Hart' } }, today)), mia = data.booking(id).clientId;
  const about = { kind: 'INVOICE', status: 'SENT', incomeType: 'EVENTS', clientId: mia, issueDate: today, dueDate: today + 14, depositCents: 0, depositDueDate: null, includesGst: 0, notes: '', quoteId: null, bookingId: null };
  const invoice = await act(s => actions.saveDocument(s, data, { invoice: about, lines: [{ description: 'Ceremony', quantity: 1, unitCents: 90_000 }] }, [id]));
  const contract = await act(s => s.put('contracts', newContract(data, { bookingId: id }, today))), before = data.booking(id), words = () => data.contracts.find(c => c.id === contract).clauses;
  assert.ok(words().includes('will play for Mia Hart') && words().includes('The fee is $900.00'));
  const newClient = { name: 'Ada Finch' }, follow = followOn(data, [[before, { ...before, clientId: UNSAVED_CLIENT }]], today, newClient);
  assert.equal(follow.size, 2);
  assert.deepEqual(describeFollowOn(data, follow)[0], `${data.invoice(invoice).number} would be made out to Ada Finch instead of Mia Hart. You’ve already sent it, so send it again afterwards.`);
  await act(s => actions.saveBooking(s, data, { ...bookingForm(before), newClient }, today, { follow }));
  const ada = data.booking(id).clientId;
  assert.deepEqual([data.client(ada).name, data.invoice(invoice).clientId, data.contracts.find(c => c.id === contract).clientId], ['Ada Finch', ada, ada]);
  assert.ok(words().includes('will play for Ada Finch') && words().includes('The fee is $900.00') && !words().includes('Mia'));
  // Whoever has paid towards it keeps it.
  await act(s => s.put('payments', { invoiceId: invoice, date: today, amountCents: 30_000, method: 'Cash', creditInvoiceId: null }));
  const now = data.booking(id);
  assert.equal(followOn(data, [[now, { ...now, clientId: mia }]], today).madeOut.size, 0);
});

/** A wedding that a planner booked, c3, and somebody else pays for, c1. */
const planned = () => act(s => actions.saveBooking(s, data, withBookingPayer(bookingForm(newBooking(data.settings, today + 40, 'c3')), 'c1'), today));

test('who booked and who gets the invoice are two clients, and both can be new', async () => {
  const form = { ...bookingForm(newBooking(data.settings, today + 40, null)), newClient: { name: ' Jo Lim ' }, everyWeeks: 1, times: 2 }, name = id => data.client(id).name;
  assert.equal(bookingProblem({ ...form, newPayer: { name: ' ' } }), 'Add a name for who the invoice goes to, or choose the same client.');
  const id = await act(s => actions.saveBooking(s, data, { ...form, newPayer: { name: 'Mia Hart ', businessName: 'Hart Trust' } }, today)), booking = data.booking(id);
  assert.deepEqual([name(contactOf(booking)), name(payerOf(booking)), isPaidByAnother(booking), data.client(payerOf(booking)).businessName], ['Jo Lim', 'Mia Hart', true, 'Hart Trust']);
  assert.ok(data.bookings.filter(b => b.seriesId === booking.seriesId).every(b => b.invoiceClientId === booking.invoiceClientId));
  assert.deepEqual([booking.clientId, booking.invoiceClientId].map(c => otherClient(data, booking, c)), ['Invoice goes to Mia Hart', 'Booked by Jo Lim']);
  assert.deepEqual([booking.clientId, booking.invoiceClientId].map(c => allBookingsOf(data, c).length), [2, 2]);
  // Whoever pays turns out to have booked, so there is one client again.
  await act(s => actions.saveBooking(s, data, withBookingClient(bookingForm(booking), booking.invoiceClientId, []), today, { wholeRun: true }));
  assert.ok(data.bookings.filter(b => b.seriesId === booking.seriesId).every(b => b.clientId === booking.invoiceClientId && b.invoiceClientId === null));
});

test('a quote and a contract go to whoever booked, and the invoice to whoever pays', async () => {
  const id = await planned(), wedding = data.booking(id), form = quote => newInvoiceForm(data, { quote, bookingId: id }, today);
  assert.deepEqual([form(true).invoice.clientId, form(false).invoice.clientId, newContract(data, { bookingId: id }, today).clientId], ['c3', 'c1', 'c3']);
  assert.deepEqual([goesToAnother(data, [wedding], 'c1', 'invoice'), goesToAnother(data, [wedding], 'c3', 'invoice')], ['Booked by Harbour View Events. The invoice goes to Priya Nair.', 'On this booking, you chose Priya Nair to get the invoice.']);
  const quote = await act(s => actions.saveInvoice(s, data, form(true)));
  assert.equal(payerFor(data, data.invoice(quote)).name, 'Priya Nair');
  const made = await act(s => actions.acceptQuote(s, data, data.invoice(quote), today));
  assert.deepEqual([data.invoice(quote).clientId, data.invoice(made).clientId], ['c3', 'c1']);
});

test('open paperwork follows whichever of the two clients changed', async () => {
  const id = await planned(), before = data.booking(id), made = [];
  for (const quote of [true, false]) made.push(await act(s => actions.saveInvoice(s, data, newInvoiceForm(data, { quote, bookingId: id }, today))));
  const [quote, invoice] = made, names = follow => [...follow.madeOut].map(([i, to]) => [data.invoice(i).number, to.name]);
  assert.deepEqual(names(followOn(data, [[before, { ...before, invoiceClientId: 'c2' }]], today)), [['INV-0005', 'Tom Whitlam']]);
  assert.deepEqual(names(followOn(data, [[before, { ...before, clientId: 'c2' }]], today)), [['Q-0002', 'Tom Whitlam']]);
  const form = { ...bookingForm(before), newClient: { name: 'Bea Lark' }, newPayer: { name: 'Cy Dunn' } }, follow = followOn(data, [[before, withUnsaved(form)]], today, form.newClient, form.newPayer);
  await act(s => actions.saveBooking(s, data, form, today, { follow }));
  assert.deepEqual([quote, invoice].map(i => data.client(data.invoice(i).clientId).name), ['Bea Lark', 'Cy Dunn']);
});

test('a client who gets the invoice for a booking can’t be deleted', async () => {
  const mia = await act(s => s.put('clients', { name: 'Mia Hart' })), form = bookingForm(data.booking('b1'));
  assert.equal(canDeleteClient(data, mia), true);
  await act(s => actions.saveBooking(s, data, withBookingPayer(form, mia), today));
  assert.equal(canDeleteClient(data, mia), false);
  await assert.rejects(store.change(s => s.remove('clients', mia)));
  await act(s => actions.saveBooking(s, data, withBookingPayer(form, 'c1'), today));
  assert.equal(data.booking('b1').invoiceClientId, null);
  await act(s => s.remove('clients', mia));
  assert.equal(data.client(mia), null);
});

test('a wedding that moves to another venue takes its travel fee with it', async () => {
  const id = await act(s => actions.saveBooking(s, data, { ...bookingForm({ ...newBooking(data.settings, today + 60, null), returnKmTenths: 400 }), newClient: { name: 'Isla May' } }, today)), clientId = data.booking(id).clientId;
  const about = { kind: 'INVOICE', status: 'SENT', incomeType: 'EVENTS', clientId, issueDate: today, dueDate: today + 60, depositCents: 30_000, depositDueDate: today + 7, includesGst: 0, notes: '', quoteId: null, bookingId: id };
  const invoice = await act(s => actions.saveDocument(s, data, { invoice: about, lines: [{ description: 'Ceremony', quantity: 1, unitCents: 90_000 }, { description: 'Travel, 40 km', quantity: 1, unitCents: 4_800 }] }, []));
  const contract = await act(s => s.put('contracts', newContract(data, { bookingId: id }, today))), before = data.booking(id), after = { ...before, date: today + 67, venue: 'Yallingup Hall', returnKmTenths: 1500 };
  const follow = followOn(data, [[before, after]], today), { number } = data.invoice(invoice);
  assert.deepEqual([follow.size, describeFollowOn(data, follow)[1]], [2, `Travel on ${number} would be $180.00 instead of $48.00, which makes it $1,080.00 altogether. You’ve already sent it, so send it again afterwards.`]);
  await act(s => actions.saveBooking(s, data, bookingForm(after), today, { follow }));
  assert.deepEqual([data.invoice(invoice).dueDate, data.invoice(invoice).depositCents, data.linesOf(invoice).map(l => [l.description, l.unitCents])], [today + 67, 30_000, [['Ceremony', 90_000], ['Travel, 150 km', 18_000]]]);
  assert.match(data.contracts.find(c => c.id === contract).clauses, /The fee is \$1,080\.00\./);
});

test('the call time, sound check and sets move with the booking', async () => {
  await act(s => s.put('invoices', { ...data.invoice('i4'), shows: 1, callMinute: 1050, soundCheckMinute: 1080, setTimes: '1110-1155,1185-1260' }));
  const before = data.booking('b3'), after = { ...before, startMinute: 1050, endMinute: 1215 }, follow = followOn(data, [[before, after]], today);
  assert.deepEqual([follow.size, describeFollowOn(data, follow)], [1, ['The times on INV-0004 would move with it: call time 4:30 pm, sound check 5:00 pm, set times 5:30 pm to 6:15 pm and 6:45 pm to 8:15 pm.']]);
  await act(s => actions.saveBooking(s, data, bookingForm(after), today, { follow }));
  const { shows, callMinute, soundCheckMinute, setTimes } = data.invoice('i4');
  assert.deepEqual([shows, callMinute, soundCheckMinute, setTimes], [1, 990, 1020, '1050-1095,1125-1215']);
  // Sets that never started with the booking are the harpist's own.
  assert.equal(followOn(data, [[{ ...after, startMinute: 900 }, { ...after, startMinute: 960 }]], today).size, 0);
});

test('a drive and hours at home follow a booking that is put right', async () => {
  const lesson = { ...newBooking(data.settings, today - 5, null), type: 'LESSON', startMinute: 600, endMinute: 645, travelMinutes: 0, returnKmTenths: 0 };
  const id = await act(s => actions.saveBooking(s, data, bookingForm(lesson), today)), gig = await act(s => actions.saveBooking(s, data, bookingForm({ ...lesson, type: 'WEDDING', venue: 'Old Mill', returnKmTenths: 400 }), today));
  const hours = await act(s => s.put('home_hours', { date: today - 5, minutes: 45, work: 'TEACHING', notes: '', bookingId: id, otherWork: '' }));
  const trip = await act(s => s.put('trips', { date: today - 5, purpose: 'Wedding', fromPlace: 'Home', toPlace: 'Old Mill', kmTenths: 400, car: '', bookingId: gig, returnTrip: 1 }));
  const put = async (which, change) => { const before = data.booking(which), after = { ...before, ...change }, follow = followOn(data, [[before, after]], today); await act(s => actions.saveBooking(s, data, bookingForm(after), today, { follow })); return follow.size; };
  assert.deepEqual([await put(id, { date: today - 4, endMinute: 660 }), await put(gig, { date: today - 6, venue: 'Town Hall', returnKmTenths: 550 }), await put(gig, { status: 'CANCELLED', date: today - 7 })], [1, 1, 0]);
  const h = data.homeHours.find(o => o.id === hours), t = data.trips.find(o => o.id === trip);
  assert.deepEqual([h.date - today, h.minutes, t.date - today, t.toPlace, t.kmTenths], [-4, 60, -6, 'Town Hall', 550]);
});

test('signing, songs, harp care and students', async () => {
  const enquiry = data.bookings.find(b => b.status === 'ENQUIRY');
  await act(s => actions.signContract(s, data, { ...data.contracts[0], id: undefined, bookingId: enquiry.id }));
  assert.equal(data.booking(enquiry.id).status, 'CONFIRMED');
  await act(s => actions.saveSong(s, data, { ...data.song('s1'), title: 'Canon in D major' }));
  assert.equal(data.setListItems.find(i => i.songId === 's1').title, 'Canon in D major');
  await act(s => s.put('care_jobs', { id: 'j1', bookedFor: today }));
  await act(s => actions.saveCare(s, { equipmentId: 'q1', jobId: 'j1', date: today, kind: 'REGULATION', title: 'Regulation' }));
  assert.equal(data.careJobs.find(j => j.id === 'j1').bookedFor, null);
  await act(s => actions.deleteStudent(s, data, data.student('st1')));
  assert.ok(data.bookings.filter(b => b.type === 'LESSON').length > 0 && data.bookings.every(b => b.studentId === null));
});

test('something without its price or date is not kept', async () => {
  const before = store.records().size;
  for (const row of [{ unitCents: undefined }, { unitCents: NaN }, { quantity: null }]) await assert.rejects(store.change(s => s.put('invoice_lines', { invoiceId: 'i4', description: 'Playing', quantity: 1, unitCents: 100, ...row })), /has no value/);
  assert.equal(store.records().size, before);
});

test('the checklist for a year opens that year of a list', () => {
  const lists = yearChecks(data, 2020, today, 600).map(c => c.route).filter(r => /^(expenses|trips|home-hours)/.test(r));
  assert.deepEqual(lists, ['expenses?year=2020', 'trips?year=2020', 'home-hours?year=2020']);
});

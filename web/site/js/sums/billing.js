/*
 * The thinking behind quotes, invoices and payments, with no screens in it. The same as
 * domain/Invoicing.kt and feature/invoices/{Billing,SeveralBookings,Credit}.kt on the phone.
 */
import { asDuration, asKm, asLongDate, asMoney, asSentence, asShortDate, dateOf, distinct, filled, groupBy, gstIn, inYear, lower, percentOf, sorted, sum } from '../formats.js';
import { NUMBER_PREFIX, ownWords } from '../words.js';
import { greeting } from '../data.js';
import { nameAndBusiness } from './clients.js';
import { bookingCount, drivenKmTenths, isActive, playingMinutes, runOf, startOf } from './planning.js';
import { NEW_PA, isByHarp, paOf, priceName, priceOn, pricesOn } from './prices.js';
import { asDates, bookerOf, kindOfEvent } from './wording.js';

export const documentNumber = (kind, n) => NUMBER_PREFIX[kind] + String(n).padStart(4, '0');
export const STATES = {
  DRAFT: 'Draft', SENT: 'Sent', ACCEPTED: 'Accepted', DECLINED: 'Declined', EXPIRED: 'Expired',
  UNPAID: 'Unpaid', PART_PAID: 'Part paid', OVERDUE: 'Overdue', PAID: 'Paid', VOID: 'Void',
};
export const totalOf = lines => sum(lines, l => l.quantity * l.unitCents);

/** What has to be paid next on an invoice for a total, once some of it is paid. */
export function amountDue(invoice, total, paid, today) {
  const owing = total - paid, depositDate = invoice.depositDueDate ?? invoice.dueDate;
  if (owing <= 0) return null;
  // Once the final date passes, everything is owed, not just a deposit that was never paid. The same goes for a deposit as big as the total, which can happen when some of the bookings are called off.
  return paid < invoice.depositCents && invoice.depositCents < total && depositDate < invoice.dueDate && today <= invoice.dueDate
    ? { cents: invoice.depositCents - paid, date: depositDate, isDeposit: true }
    : { cents: owing, date: invoice.dueDate, isDeposit: false };
}
/** Everything worked out from an invoice, its lines and its payments. Use this and never repeat the sums. */
export function summarise(data, invoice, today) {
  const total = totalOf(data.linesOf(invoice.id)), paid = sum(data.paymentsOf(invoice.id), p => p.amountCents), owing = total - paid;
  const nextDue = invoice.kind === 'INVOICE' && invoice.status === 'SENT' ? amountDue(invoice, total, paid, today) : null;
  let state = invoice.status;
  if (state === 'SENT') {
    if (invoice.kind === 'QUOTE') state = invoice.dueDate < today ? 'EXPIRED' : 'SENT';
    else state = owing <= 0 ? 'PAID' : nextDue && nextDue.date < today ? 'OVERDUE' : paid > 0 ? 'PART_PAID' : 'UNPAID';
  }
  return { invoice, totalCents: total, gstCents: invoice.includesGst ? gstIn(total) : 0, paidCents: paid, owingCents: owing, state, nextDue };
}
/** Sent invoices with money still to come, soonest due first. */
export const unpaidInvoices = (data, today) => sorted(data.invoices.map(i => summarise(data, i, today)).filter(s => s.nextDue), s => s.nextDue.date);
export const owedBy = (data, clientId, today) => sum(data.invoices.filter(i => i.clientId === clientId).map(i => summarise(data, i, today)).filter(s => s.nextDue), s => s.owingCents);
/** A client's quotes and invoices, newest first. Any with money still to come go before the rest, so that newer ones already paid never hide them. */
export function invoicesOf(data, clientId, today) {
  const owing = unpaidInvoices(data, today).map(s => s.invoice).filter(i => i.clientId === clientId), first = new Set(owing);
  return [...owing, ...data.invoices.filter(i => i.clientId === clientId && !first.has(i))];
}
/** Quotes and invoices for this client's bookings that went to somebody else, such as their planner, newest first. */
export const madeOutToOthers = (data, clientId) => sorted(
  distinct(data.bookingsOf(clientId).flatMap(b => data.invoicesCovering(b.id)).filter(i => i.clientId !== clientId)), i => i.id).reverse();

/** "Due tomorrow", "6 days late". */
export function whenDue(due, today) {
  const days = due.date - today;
  if (days === 0) return 'Due today';
  if (days === 1) return 'Due tomorrow';
  if (days === -1) return '1 day late';
  if (days < 0) return `${-days} days late`;
  return days <= 14 ? `Due in ${days} days` : `Due ${asShortDate(due.date, today)}`;
}
/** "$300.00 deposit due tomorrow", or just "Due tomorrow" when that is the whole amount. */
export function nextText(summary, today) {
  const due = summary.nextDue;
  if (!due) return '';
  if (!due.isDeposit && summary.paidCents <= 0) return whenDue(due, today);
  return `${asMoney(due.cents)} ${due.isDeposit ? 'deposit' : 'balance'} ${lower(whenDue(due, today))}`;
}
export const stillOwed = summary => `${summary.invoice.number} still asks for ${asMoney(summary.owingCents)}`;

// Which bookings have been charged for

const LESSONS_WAIT_DAYS = 28, NEXT_LESSON_DAYS = 14, LOOK_BACK_DAYS = 180, QUOTE_DAYS = 30, TERM_BREAK_DAYS = 14;
/** A year ahead, as next term’s lessons are often invoiced before the holidays, and a quote can be for a whole year of evenings. */
const LOOK_AHEAD_DAYS = 370;

/** Going ahead or might be, and not already on an invoice. */
export const isOpen = (data, booking, exceptInvoice = null) => isActive(booking) && !booking.noCharge &&
  !data.invoicesCovering(booking.id).some(i => i.id !== exceptInvoice && i.kind === 'INVOICE' && i.status !== 'VOID');
/** Nobody has been asked to pay for this booking yet, and somebody could be. */
export const isUnbilled = (data, booking, exceptInvoice = null) => booking.status !== 'ENQUIRY' && isOpen(data, booking, exceptInvoice);
/** Whether a booking that was played still has nothing to charge for it. Lessons are looked after by lessonsToBill. */
export const needsInvoice = (data, booking) => booking.type !== 'LESSON' && isUnbilled(data, booking);
const between = (day, from, to) => day >= from && day <= to;

/** What a quote to this client could be for, soonest first. */
export const quotable = (data, clientId, today) => sorted(data.bookings.filter(b => b.clientId === clientId && between(b.date, today, today + LOOK_AHEAD_DAYS) && isOpen(data, b)), startOf);
/** Which bookings a quote asked for on this one starts with. An enquiry about a run is about all of it. */
export function toQuote(data, booking, today) {
  if (booking.type !== 'LESSON' && booking.seriesId === null) return [];
  if (booking.status !== 'ENQUIRY') return [booking];
  return runOf(data.bookings, booking).filter(b => b.id === booking.id || (b.status === 'ENQUIRY' && b.clientId === booking.clientId && b.date >= today && isOpen(data, b)));
}
/** What an invoice to this client could cover, oldest first. [invoiceId] is the one being edited, whose own bookings can stay on it. */
export const billable = (data, clientId, today, invoiceId = null) => sorted(
  data.bookings.filter(b => b.clientId === clientId && between(b.date, today - LOOK_BACK_DAYS, today + LOOK_AHEAD_DAYS) && isUnbilled(data, b, invoiceId)), startOf);
/**
 * What an invoice or a contract for this client could be about, latest first. [chosen] is what it is about already.
 * A client with no bookings may be paying for somebody else's, so they are offered every one.
 */
export function bookingsToChoose(data, clientId, chosen) {
  const any = !clientId || !data.bookings.some(b => b.clientId === clientId && b.status !== 'CANCELLED');
  return sorted(data.bookings.filter(b => b.id === chosen || (b.status !== 'CANCELLED' && (any || b.clientId === null || b.clientId === clientId))), b => -b.date);
}
/** Splits a run of bookings where it stops for a while, as lessons do for the school holidays. Fortnightly ones stay together. */
export function byTerm(bookings) {
  const all = sorted(bookings, startOf), gaps = all.slice(1).map((b, i) => b.date - all[i].date), usual = Math.min(...gaps.filter(g => g > 0)), terms = [];
  all.forEach((b, i) => { if (!i || (gaps[i - 1] >= TERM_BREAK_DAYS && gaps[i - 1] > usual * 2)) terms.push([b]); else terms.at(-1).push(b); });
  return terms;
}
/** What students pay for besides lessons. */
const NOT_LESSONS = /\b(hire|hiring|rent|rental|loan|bond|strings?|books?|sheet music|exams?|repairs?|concerts?|recitals?|tickets?|accompan\w*)\b/i;
/** Whether an invoice says it is only for something else, such as hiring a harp to a student. */
function isBesidesLessons(data, invoice) {
  const items = data.linesOf(invoice.id).filter(l => l.unitCents > 0 && !l.description.startsWith('Travel'));
  return items.length > 0 && items.every(l => NOT_LESSONS.test(l.description) && !/lesson/i.test(l.description));
}
/** The last time this client was invoiced for lessons without saying which ones. Lessons up to then were probably on it. */
const lessonsPaidUpTo = (data, clientId) => Math.max(-Infinity, ...data.invoices
  .filter(i => i.clientId === clientId && i.kind === 'INVOICE' && i.status !== 'VOID' && i.incomeType === 'LESSONS' && i.bookingId === null && !data.bookingsOn(i.id).length && !isBesidesLessons(data, i))
  .map(i => i.issueDate));
/** Which of [billable] to start with: what has already happened, unless an earlier invoice was probably for it. */
export function toBillNow(data, clientId, today) {
  const paidUpTo = lessonsPaidUpTo(data, clientId), past = billable(data, clientId, today).filter(b => b.date < today || b.status === 'COMPLETED');
  const lessons = past.filter(b => b.type === 'LESSON' && b.date > paidUpTo);
  return lessons.length ? lessons : past.filter(b => b.type !== 'LESSON');
}
/** What an invoice could be for: [now] is due already, [ahead] is still to come, and the rest of [open] was probably on an earlier invoice. */
export function waitingToBill(now, ahead, open) {
  const notYet = bookings => `${bookingCount(bookings)} ${bookings.length === 1 ? 'isn’t' : 'aren’t'} on an invoice yet`;
  if (now.length) return notYet(now);
  if (ahead.length) return notYet(ahead) + (ahead.length === 1 ? ', still to come' : ', all still to come');
  return `${bookingCount(open)} from before your last invoice`;
}
/** Lessons each client has had and not been invoiced for. The one whose lessons have waited longest comes first. */
export const lessonsToBill = (data, today) => sorted(data.clients
  .map(client => ({ client, lessons: toBillNow(data, client.id, today).filter(b => b.type === 'LESSON') }))
  .filter(w => w.lessons.length), w => w.lessons[0].date);
/** For changing a student's price, which goes on every lesson that isn't on an invoice yet and has no fee of its own, even ones taught before it changed. Empty when there are none. */
export function taughtAtOldPrice(data, changed, today) {
  const lessons = !changed.lessonCents ? [] : toBillNow(data, changed.clientId, today)
    .filter(b => b.type === 'LESSON' && b.studentId === changed.id && b.feeCents === null && ![0, changed.lessonCents].includes(usualPrice(data, changed.clientId, lineName(data, b), b)));
  if (!lessons.length) return '';
  const day = asShortDate(lessons[0].date, today);
  return lessons.length === 1 ? `The lesson on ${day} isn’t on an invoice yet, so it would be charged at this price too. Invoice it first if it was at the old one.`
    : `${lessons.length} lessons since ${day} aren’t on an invoice yet, so they would be charged at this price too. Invoice them first if they were at the old one.`;
}
/** Lessons that have happened with nobody down to pay for them, oldest first. */
export const lessonsWithoutClient = (data, today) => sorted(
  data.bookings.filter(b => b.type === 'LESSON' && b.clientId === null && b.date >= today - LOOK_BACK_DAYS && b.date < today && isUnbilled(data, b)), startOf);
/** The ones worth a reminder, because they have waited a month or no more are booked for now. */
export const lessonsWaiting = (data, today) => lessonsToBill(data, today).filter(w => w.lessons[0].date <= today - LESSONS_WAIT_DAYS ||
  !data.bookings.some(b => b.clientId === w.client.id && b.type === 'LESSON' && isActive(b) && b.status !== 'COMPLETED' && between(b.date, today, today + NEXT_LESSON_DAYS)));

// Quotes and invoices while they are being edited. A form is {invoice, lines, asksDeposit, covers, depositPercent, lastKey},
// and a line is {key, kind, description, quantity, cents, group}. Cents are what was typed, so a discount is positive.

const LINE_ORDER = { ITEM: 0, TRAVEL: 1, DISCOUNT: 2 };
export const newLine = (kind = 'ITEM', more = {}) => ({ key: 0, kind, description: '', quantity: 1, cents: 0, group: '', ...more });
export const isBlankLine = line => line.cents === 0 && (!line.description.trim() || line.kind === 'DISCOUNT');
export const lineTotal = line => (line.kind === 'DISCOUNT' ? -line.cents : line.quantity * line.cents);
export const formTotal = form => sum(form.lines, lineTotal);
const formFor = (invoice, lines, covers = [], depositPercent = 0) => ({ invoice, lines, asksDeposit: invoice.depositCents > 0, covers, depositPercent, lastKey: Math.max(0, ...lines.map(l => l.key)) });
export const editInvoice = (form, change) => ({ ...form, invoice: { ...form.invoice, ...change } });
/** The shares of the total to offer as a deposit. */
export const DEPOSIT_PERCENTS = [20, 25, 30, 50];
/** Asks for a share of the total. Without [percent], one that was chosen before follows the lines as they change. 0 is an amount that was typed. */
export function withDepositShare(form, percent = form.depositPercent) {
  return percent ? editInvoice({ ...form, depositPercent: percent }, { depositCents: percentOf(formTotal(form), percent) }) : form;
}
/** Travel stays under what was played, and discounts stay last. */
export function addLine(form, line) {
  const keyed = { ...line, key: form.lastKey + 1 }, at = form.lines.findIndex(l => LINE_ORDER[l.kind] > LINE_ORDER[line.kind]);
  const lines = [...form.lines];
  lines.splice(at < 0 ? lines.length : at, 0, keyed);
  return { ...form, lines, lastKey: keyed.key };
}
/** An untouched first line is only a starting point, so whatever is chosen takes its place. */
const withoutBlanks = form => ({ ...form, lines: form.lines.filter(l => !(l.kind === 'ITEM' && isBlankLine(l))) });
export const addInstead = (form, line) => addLine(withoutBlanks(form), line);
export const packageLine = price => newLine('ITEM', { description: [priceName(price), price.item.description].filter(t => t.trim()).join('\n'), cents: price.cents });
/** Puts something from the price list on. When Harpy has already made a line for the bookings and only the price is missing, it goes there. */
export function addPrice(form, price) {
  const line = packageLine(price), unpriced = form.lines.filter(l => l.group && l.cents === 0);
  if (unpriced.length !== 1 || price.item.isPa) return addInstead(form, line);
  return rewriteLine(form, unpriced[0].key, { description: `${unpriced[0].description}\n${line.description}`, cents: line.cents });
}
/** Writes a line again where it is, with a new key so that its fields show what it says now. */
const rewriteLine = (form, key, change) => ({ ...editLine(form, key, { ...change, key: form.lastKey + 1 }), lastKey: form.lastKey + 1 });
export const editLine = (form, key, change) => ({ ...form, lines: form.lines.map(l => (l.key === key ? { ...l, ...change } : l)) });
/** What to store, once there are no problems. */
export const savedInvoice = ({ invoice, asksDeposit }) => ({
  ...invoice, depositCents: asksDeposit ? invoice.depositCents : 0, depositDueDate: asksDeposit && invoice.kind !== 'QUOTE' ? invoice.depositDueDate : null, notes: invoice.notes.trim(), number: invoice.number.trim(),
  otherCallsName: ownWords(invoice.otherCalls > 0, invoice.otherCallsName),
});
export const savedLines = form => form.lines.filter(l => !isBlankLine(l)).map(l => ({ description: l.description.trim(), quantity: l.quantity, unitCents: l.kind === 'DISCOUNT' ? -l.cents : l.cents }));

/**
 * What's wrong with the number that was typed, or ''. A new one can go without, as Harpy gives it the next.
 * One sent before the harpist had Harpy keeps the number that the client knows.
 */
export function numberProblem(data, { invoice }) {
  const number = invoice.number.trim().toLowerCase(), other = data.invoices.find(i => i.id !== invoice.id && i.number.toLowerCase() === number), who = other && data.client(other.clientId)?.name.trim();
  if (!number) return invoice.id ? 'Enter the number' : '';
  return other ? `${other.number} is already used${who ? ` for ${who}` : ''}` : '';
}
/** What has to be fixed, by where it is on the form. [first] is the first of them, or null. [number] is what numberProblem says. */
export function invoiceProblems(form, number = '') {
  const { invoice } = form, isQuote = invoice.kind === 'QUOTE', filledIn = form.lines.filter(l => !isBlankLine(l)), total = formTotal(form), deposit = invoice.depositDueDate;
  const lines = {};
  for (const line of filledIn) {
    if (!line.description.trim()) lines[line.key] = 'Say what this is for';
    // Harpy put this line here, so one without a price is easy to miss.
    else if (line.group && line.cents === 0) lines[line.key] = 'Add the price';
  }
  const found = {
    client: invoice.clientId ? '' : 'Choose a client',
    lines,
    total: !filledIn.length ? 'Add at least one item' : total <= 0 ? 'The total has to be more than $0' : '',
    dueDate: invoice.dueDate >= invoice.issueDate ? '' : isQuote ? 'A quote can’t end before its date' : 'Payment can’t be due before the invoice date',
    deposit: !form.asksDeposit ? '' : invoice.depositCents <= 0 ? 'Enter the deposit, or turn it off' : total > 0 && invoice.depositCents >= total ? 'The deposit has to be less than the total' : '',
    number,
    depositDate: !form.asksDeposit || isQuote || deposit === null ? '' : deposit < invoice.issueDate ? 'The deposit can’t be due before the invoice date' : deposit >= invoice.dueDate ? 'The deposit has to be due before the balance' : '',
  };
  return { ...found, first: [found.client, ...form.lines.map(l => lines[l.key]), found.total, found.number, found.dueDate, found.deposit, found.depositDate].find(Boolean) ?? null };
}

/** The day that a deposit holds, and that the rest is due by. With several bookings it is the first one going ahead. */
const firstDay = bookings => { const days = bookings.filter(isActive).map(b => b.date); return days.length ? Math.min(...days) : null; };
/**
 * Without a deposit, payment is due after the usual number of days. With one, the deposit is due then
 * and the balance on the day of the booking, or the deposit is due at once if the booking is too soon.
 */
export function dueDates(issued, termDays, bookingDate, hasDeposit) {
  const usual = issued + termDays;
  if (!hasDeposit) return { balance: usual, deposit: null };
  const balance = bookingDate !== null && bookingDate > issued ? bookingDate : usual > issued ? usual : issued + 14;
  return { balance, deposit: usual < balance ? usual : issued };
}
export const quoteEnds = (issued, bookingDate) => (bookingDate !== null && bookingDate > issued ? Math.min(issued + QUOTE_DAYS, bookingDate) : issued + QUOTE_DAYS);
export const travelCents = (kmTenths, centsPerKm) => Math.trunc((kmTenths * centsPerKm + 5) / 10);
export const travelLine = (kmTenths, centsPerKm) => newLine('TRAVEL', { description: `Travel, ${asKm(kmTenths)}`, cents: travelCents(kmTenths, centsPerKm) });
const travelLineFor = (data, tenths) => {
  const rate = data.settings.travelFeeCentsPerKm;
  return tenths > 0 && rate > 0 ? travelLine(tenths, rate) : null;
};
/** How far an invoice for several bookings says it is. One written before Harpy knew that a drive can do for two goes on counting each. */
export const WAYS_TO_COUNT_KM = [drivenKmTenths, bookings => sum(bookings, b => b.returnKmTenths)];
const sameLine = (a, b) => ['kind', 'description', 'quantity', 'cents', 'group'].every(k => a[k] === b[k]);

/**
 * The travel fee for another distance, at the rate this document already has. Null when it doesn't
 * charge for [from], because then the fee is the harpist's own, or there isn't one.
 */
export function withTravel(form, from, to) {
  if (from <= 0 || from === to) return null;
  const rateOf = line => Math.trunc((line.cents * 10 + Math.trunc(from / 2)) / from), line = form.lines.find(l => sameLine(l, travelLine(from, rateOf(l))));
  if (!line) return null;
  if (to > 0) return editLine(form, line.key, { ...travelLine(to, rateOf(line)), key: line.key });
  return form.lines.length > 1 ? { ...form, lines: form.lines.filter(l => l !== line) } : null;
}

/** What this client pays for when an invoice isn't for one booking, such as a month of lessons. */
export function usualIncome(data, clientId) {
  if (!clientId) return 'EVENTS';
  const theirs = data.bookings.filter(b => b.clientId === clientId && b.status !== 'CANCELLED');
  return (theirs.length ? theirs.every(b => b.type === 'LESSON') : data.studentsOf(clientId).length > 0) ? 'LESSONS' : 'EVENTS';
}

/** "Harp lesson, Mia, 45 min". Bookings with the same name share a line on the invoice, so this names one of them. */
export function lineName(data, booking) {
  const thing = booking.title.trim() || (booking.type === 'LESSON' ? 'Harp lesson' : kindOfEvent(booking));
  const student = data.student(booking.studentId)?.name.trim();
  return filled([thing, student !== undefined && student !== data.client(booking.clientId)?.name.trim() && !thing.includes(student) ? student : '', asDuration(playingMinutes(booking))]).join(', ');
}
export const firstLine = text => text.split('\n')[0].trim();

/** The price kept with the student, or what was charged for the same thing last time, or their only price for a lesson on this harp. */
function usualPrice(data, clientId, name, like) {
  const lesson = like.type === 'LESSON', own = data.student(like.studentId)?.lessonCents;
  if (lesson && own > 0) return own;
  const theirs = data.invoices.filter(i => i.clientId === clientId && i.kind === 'INVOICE' && i.status !== 'VOID');
  const before = theirs.flatMap(i => data.linesOf(i.id)).find(l => l.unitCents > 0 && firstLine(l.description) === name);
  if (before) return before.unitCents;
  if (!lesson) return 0;
  // An invoice for four lessons may be one line of four, or one line for the lot, which says nothing about the price of one.
  for (const invoice of theirs.filter(i => i.incomeType === 'LESSONS' && !isBesidesLessons(data, i))) {
    const lines = data.linesOf(invoice.id).filter(l => l.unitCents > 0);
    if (lines.length === 1 && (lines[0].quantity > 1 || data.booking(invoice.bookingId)?.type === 'LESSON')) return lines[0].unitCents;
  }
  const listed = data.packages.filter(p => p.name.toLowerCase().includes('lesson') && !p.isPa);
  return listed.length === 1 ? priceOn(listed[0], like.harp) ?? 0 : 0;
}

/** What to charge for each of [bookings], which share a line. Fees typed on them come first, and when those differ the price is left for the harpist. */
function priceEach(data, bookings, clientId, name) {
  const prices = distinct(bookings.map(b => b.feeCents ?? usualPrice(data, clientId, name, b)));
  return prices.length === 1 ? prices[0] : 0;
}
/** The fee on the booking, for the package that it was priced from or for playing. */
function feeLineFor(data, booking) {
  if (!booking || booking.feeCents === null) return null;
  const item = data.packageOf(booking), cents = booking.feeCents;
  return item ? packageLine({ item, harp: isByHarp(item) ? booking.harp : null, cents }) : newLine('ITEM', { description: lineName(data, booking), cents });
}
/** A line for the PA at these bookings, or one for each price it has. When it's part of the fee, clients still see that it's coming. */
function paLinesFor(data, bookings) {
  const pa = paOf(data) ?? NEW_PA, costs = groupBy(bookings.map(b => b.paCents).filter(c => c !== null), c => c);
  return [...costs].map(([cents, all]) => ({ ...packageLine({ item: cents > 0 ? pa : { ...pa, name: `${pa.name.trim()}, included` }, harp: null, cents }), quantity: all.length }));
}
/** What the price list has for this quote or invoice. Prices are for the harp that its bookings are on, when they are all on the same one. */
export function pricesFor(data, { invoice, covers }) {
  const harps = distinct([invoice.bookingId, ...covers].map(id => data.booking(id)).filter(Boolean).map(b => b.harp));
  return pricesOn(data.packages, harps.length === 1 ? harps[0] : null);
}
/** The harpist's own words for a PA, wherever they are on an invoice. */
const OWN_PA = /\bPA\b/;
/** Has the lines for the PA that go with some bookings now, in place of the ones [from] before. Null when that changes nothing, or the harpist has written them in their own way. */
function withPaLines(form, from, to) {
  const ours = from.map(line => form.lines.find(l => sameLine(l, line))).filter(Boolean);
  const isOwn = from.length ? ours.length < from.length : form.lines.some(l => OWN_PA.test(l.description));
  if (isOwn || (from.length === to.length && from.every((l, i) => sameLine(l, to[i])))) return null;
  if (from.length === 1 && to.length === 1) return rewriteLine(form, ours[0].key, to[0]);
  return to.reduce((next, line) => addLine(next, line), { ...form, lines: form.lines.filter(l => !ours.includes(l)) });
}

/** Links the form to one booking, swapping its fee, the PA and the travel unless the harpist has changed them. */
export function withBooking(data, form, booking) {
  const before = data.booking(form.invoice.bookingId), playedAt = b => (b ? [feeLineFor(data, b), ...paLinesFor(data, [b])].filter(Boolean) : []);
  const ours = [travelLineFor(data, before?.returnKmTenths ?? 0), ...playedAt(before)].filter(Boolean), played = playedAt(booking);
  // An untouched first line is only a starting point.
  const kept = form.lines.filter(l => !ours.some(o => sameLine(l, o)) && !(played.length && l.kind === 'ITEM' && isBlankLine(l)));
  let next = { ...form, lines: kept };
  if (!kept.some(l => l.kind === 'ITEM')) for (const line of played) next = addLine(next, line);
  next = editInvoice(next, {
    bookingId: booking?.id ?? null, clientId: form.invoice.clientId || (booking?.clientId ?? null),
    incomeType: booking ? (booking.type === 'LESSON' ? 'LESSONS' : 'EVENTS') : form.invoice.incomeType,
  });
  const travel = travelLineFor(data, booking?.returnKmTenths ?? 0);
  if (travel && !kept.some(l => l.kind === 'TRAVEL')) next = addLine(next, travel);
  // The dates of something already saved are the harpist's own choice.
  if (form.invoice.id) return next;
  if (form.invoice.kind === 'QUOTE') return editInvoice(next, { dueDate: quoteEnds(form.invoice.issueDate, booking?.date ?? null) });
  return form.asksDeposit ? withDeposit(data, next, true) : next;
}

export function withDeposit(data, form, wanted) {
  if (form.invoice.kind === 'QUOTE') return { ...form, asksDeposit: wanted };
  const dates = usualDates(data, { ...form, asksDeposit: wanted });
  return editInvoice({ ...form, asksDeposit: wanted }, { dueDate: dates.balance, depositDueDate: dates.deposit });
}
/** When it would be due if nobody had chosen the dates. */
function usualDates(data, { invoice, covers, asksDeposit }) {
  const first = firstDay([invoice.bookingId, ...covers].map(id => data.booking(id)).filter(Boolean));
  return invoice.kind === 'QUOTE' ? { balance: quoteEnds(invoice.issueDate, first), deposit: invoice.depositDueDate } : dueDates(invoice.issueDate, data.settings.paymentTermDays, first, asksDeposit);
}
/** Dates it [day]. On a new one, the dates that Harpy filled in follow, and any that the harpist chose stay. */
export function withIssueDate(data, form, day) {
  const dated = editInvoice(form, { issueDate: day }), { id, dueDate, depositDueDate } = form.invoice;
  // The dates of something already saved are the harpist's own choice.
  if (id) return dated;
  const before = usualDates(data, form), after = usualDates(data, dated);
  return editInvoice(dated, { dueDate: dueDate === before.balance ? after.balance : dueDate, depositDueDate: depositDueDate === before.deposit ? after.deposit : depositDueDate });
}

/**
 * Makes the form charge for exactly these bookings, in place of any it had. A line that stays keeps
 * its price, and the PA and the travel fee follow unless the harpist has changed them.
 */
export function withBookings(data, form, chosen) {
  const isQuote = form.invoice.kind === 'QUOTE', before = form.covers.map(id => data.booking(id)).filter(Boolean);
  const way = WAYS_TO_COUNT_KM.find(km => { const line = travelLineFor(data, km(before)); return line && form.lines.some(l => sameLine(l, line)); });
  const oldTravel = way && travelLineFor(data, way(before));
  const loose = withBooking(data, form, null), groups = groupBy(sorted(chosen, startOf), b => lineName(data, b));
  // The harpist may have reworded the name or added something under the dates.
  const now = (line, bookings) => {
    const words = line.description.split('\n');
    return { description: [words[0], asDates(bookings.map(b => b.date)), ...words.slice(2)].join('\n'), quantity: bookings.length };
  };
  const kept = loose.lines.filter((line, at) => (line.group ? groups.has(line.group) && loose.lines.findIndex(l => l.group === line.group) === at : !isBlankLine(line) && !(oldTravel && sameLine(line, oldTravel))));
  let next = { ...loose, lines: kept, covers: chosen.map(b => b.id) };
  next = editInvoice(next, {
    clientId: next.invoice.clientId || (chosen.find(b => b.clientId !== null)?.clientId ?? null),
    // The dates of something already saved are the harpist's own choice.
    dueDate: isQuote && !next.invoice.id ? quoteEnds(next.invoice.issueDate, chosen.length ? Math.min(...chosen.map(b => b.date)) : null) : next.invoice.dueDate,
  });
  if (next.asksDeposit && !isQuote && !next.invoice.id) next = withDeposit(data, next, true);
  for (const [name, group] of groups) {
    const line = kept.find(l => l.group === name);
    if (line) { next = rewriteLine(next, line.key, now(line, group)); continue; }
    // The harpist may have written up the ones it had in their own way, and then only the new ones need a line.
    const theirs = group.filter(b => !form.covers.includes(b.id));
    if (theirs.length) next = addLine(next, newLine('ITEM', { ...now({ description: name }, theirs), cents: priceEach(data, theirs, next.invoice.clientId, name), group: name }));
  }
  next = withPaLines(next, paLinesFor(data, before), paLinesFor(data, chosen)) ?? next;
  // If it had a distance and no travel, the harpist took that off.
  const travel = (way || !before.some(b => b.returnKmTenths > 0)) && travelLineFor(data, (way ?? drivenKmTenths)(chosen));
  if (travel && !next.lines.some(l => l.kind === 'TRAVEL')) next = addLine(next, travel);
  if (!chosen.length) return !next.lines.length && !data.packages.length ? addLine(next, newLine()) : next;
  // Once there are some, the kind of income may be the harpist's own choice.
  if (form.covers.length) return next;
  return editInvoice(next, { incomeType: chosen.every(b => b.type === 'LESSON') ? 'LESSONS' : 'EVENTS' });
}
/** Items beside the lessons on this client's last invoice for some, such as hiring a harp, that a new one might need as well. */
export function alsoLastTime(data, form) {
  const { id, kind, clientId } = form.invoice;
  if (id || kind === 'QUOTE' || !form.covers.length) return [];
  const last = data.invoices.filter(i => i.clientId === clientId && i.kind === 'INVOICE' && i.status !== 'VOID' && data.bookingsOn(i.id).length)
    .reduce((latest, i) => (latest && (latest.issueDate - i.issueDate || (latest.id < i.id ? -1 : 1)) > 0 ? latest : i), null);
  if (!last) return [];
  // A PA goes by the bookings, so it's there already when these need one.
  const not = [...[...form.lines, ...paLinesFor(data, data.bookingsOn(last.id))].map(l => firstLine(l.description)), ...data.bookingsOn(last.id).map(b => lineName(data, b))];
  return invoiceFormFor(data, last).lines.filter(l => l.kind === 'ITEM' && !l.group && l.cents > 0 && !not.includes(firstLine(l.description)) && !/lesson/i.test(l.description));
}
/** Taking a line off also lets go of the bookings it was for, so that they still count as not invoiced. */
export const withoutLine = (data, form, line) => ({
  ...form, lines: form.lines.filter(l => l.key !== line.key),
  covers: !line.group ? form.covers : form.covers.filter(id => { const b = data.booking(id); return !b || lineName(data, b) !== line.group; }),
});

/**
 * Makes it out to someone else. It stays on its booking, because a planner, a venue or a plan manager can pay
 * for one that somebody else made. Without a booking the kind of income follows, unless the harpist chose it.
 */
export function withClient(data, form, clientId) {
  const { invoice, covers } = form, untouched = invoice.bookingId === null && !covers.length && invoice.incomeType === usualIncome(data, invoice.clientId);
  return editInvoice(form, { clientId, incomeType: untouched ? usualIncome(data, clientId) : invoice.incomeType });
}
/** Says so when what is being written, such as an "invoice", goes to someone who didn't book it, because that can also be a slip. [name] is a client who isn't saved yet. */
export function goesToAnother(data, bookings, clientId, what, name = data.client(clientId)?.name ?? '') {
  const bookers = distinct(bookings.map(b => bookerOf(data, b, clientId)?.name.trim()).filter(Boolean));
  return name.trim() && bookers.length ? `Booked by ${asSentence(bookers)}. The ${what} goes to ${name.trim()}.` : '';
}
/** Whose bookings this client has been invoiced for along with others, such as a plan manager who pays for a student's lessons. */
export const paysFor = (data, clientId) => distinct(data.invoices.filter(i => i.clientId === clientId && i.kind === 'INVOICE' && i.status !== 'VOID')
  .flatMap(i => data.bookingsOn(i.id)).map(b => b.clientId)).filter(c => c !== null && c !== clientId);

/** [toBill] starts it with whatever this client has had and not been invoiced for. */
export function newInvoiceForm(data, { quote = false, bookingId = null, clientId = null, toBill = false }, today) {
  const booking = data.booking(bookingId), client = data.client(clientId);
  const blank = formFor({
    kind: quote ? 'QUOTE' : 'INVOICE', number: '', status: 'DRAFT', incomeType: usualIncome(data, client?.id), clientId: booking?.clientId ?? client?.id ?? null, bookingId: null,
    issueDate: today, dueDate: quote ? quoteEnds(today, null) : dueDates(today, data.settings.paymentTermDays, null, false).balance,
    depositCents: 0, depositDueDate: null, includesGst: data.settings.gstRegistered, notes: '', quoteId: null,
    rehearsals: 0, shows: 0, otherCalls: 0, otherCallsName: '', callMinute: null, soundCheckMinute: null, setTimes: '',
    // With nothing on the price list, the only way to start is to type an item.
  }, data.packages.length ? [] : [newLine('ITEM', { key: 1 })]);
  const own = toBill && client ? toBillNow(data, client.id, today) : [], several = own.length || !toBill || !client ? own : paysFor(data, client.id).flatMap(c => toBillNow(data, c, today));
  if (several.length) return withBookings(data, blank, several);
  if (!booking) return blank;
  if (quote) { const run = toQuote(data, booking, today); return run.length ? withBookings(data, blank, run) : withBooking(data, blank, booking); }
  // A lesson says all that its line needs, and more of them can join it.
  return booking.type === 'LESSON' ? withBookings(data, blank, [booking]) : withBooking(data, blank, booking);
}

/** Finds the lines of a stored invoice that were made from its bookings, so that they can be changed together. */
function markCovered(data, form) {
  const covered = form.covers.map(id => data.booking(id)).filter(Boolean), names = distinct(covered.map(b => lineName(data, b))), pa = paLinesFor(data, covered);
  const items = form.lines.filter(l => l.kind === 'ITEM' && !pa.some(p => sameLine(l, p)));
  return {
    ...form, lines: form.lines.map(line => {
      // With one line for one kind of booking, they belong together whatever the harpist has called it.
      const name = names.find(n => n === firstLine(line.description)) ?? (names.length === 1 && items.length === 1 && items[0] === line ? names[0] : undefined);
      return line.kind === 'ITEM' && name !== undefined ? { ...line, group: name } : line;
    }),
  };
}
export function invoiceFormFor(data, invoice) {
  const lines = data.linesOf(invoice.id).map((l, i) => ({
    key: i + 1, kind: l.unitCents < 0 ? 'DISCOUNT' : l.description.startsWith('Travel') ? 'TRAVEL' : 'ITEM', description: l.description,
    quantity: l.unitCents < 0 ? 1 : l.quantity, cents: l.unitCents < 0 ? -l.unitCents * l.quantity : l.unitCents, group: '',
  }));
  const covers = data.bookingsOn(invoice.id).map(b => b.id), one = data.booking(invoice.bookingId);
  // An invoice from before Harpy could cover several lessons is for the one it was made from, and more can join it.
  // A deposit that's been paid, or partly, stays as it was asked for.
  const share = invoice.depositCents > 0 && !data.paymentsOf(invoice.id).length ? DEPOSIT_PERCENTS.find(p => percentOf(sum(lines, lineTotal), p) === invoice.depositCents) ?? 0 : 0;
  return markCovered(data, one?.type === 'LESSON' ? formFor({ ...invoice, bookingId: null }, lines, [...covers, one.id], share) : formFor(invoice, lines, covers, share));
}

/**
 * The form once the bookings that it charges for have changed [from] what they were [to] what they are, with both in the
 * same order. What they cost follows, unless the harpist has changed it. Null when that makes no difference.
 */
export function withPrices(data, form, from, to) {
  const only = list => (list.length === 1 ? list[0] : null);
  let next = form;
  if (!form.covers.length) {
    const old = feeLineFor(data, only(from)), now = feeLineFor(data, only(to)), line = old && form.lines.find(l => sameLine(l, old));
    if (line && now && !sameLine(now, old)) next = rewriteLine(next, line.key, now);
  } else for (const [name, pairs] of groupBy(from.map((b, i) => [b, to[i]]), ([b]) => lineName(data, b))) {
    // They share a line, so it can only follow when they still cost the same as each other.
    const [old, now] = [0, 1].map(i => only(distinct(pairs.map(pair => pair[i].feeCents)))), line = form.lines.find(l => l.group === name && l.cents === old);
    if (line && now !== null && now !== old) next = rewriteLine(next, line.key, { cents: now });
  }
  next = withDepositShare(withPaLines(next, paLinesFor(data, from), paLinesFor(data, to)) ?? next);
  return next.lines.length && JSON.stringify(savedLines(next)) !== JSON.stringify(savedLines(form)) ? next : null;
}

/** An invoice or quote for several bookings, once it is only for some of them. A deposit that nobody has paid keeps its share of the total. */
export function onlyFor(data, document, some) {
  const form = withBookings(data, invoiceFormFor(data, document), some), before = totalOf(data.linesOf(document.id));
  const share = before <= 0 ? 0 : Math.trunc((document.depositCents * Math.max(formTotal(form), 0) * 2 + before) / (before * 2));
  const deposit = data.paymentsOf(document.id).length ? document.depositCents : share, first = firstDay(some);
  const days = data.bookingsOn(document.id).map(b => b.date), dueOnTheDay = document.kind === 'INVOICE' && days.length > 0 && document.dueDate === Math.min(...days);
  return editInvoice({ ...form, asksDeposit: deposit > 0 }, { depositCents: deposit, dueDate: dueOnTheDay && first !== null ? first : form.invoice.dueDate });
}

function copyOf(data, source, today, bookingDate, lines) {
  const isQuote = source.kind === 'QUOTE', dates = dueDates(today, data.settings.paymentTermDays, bookingDate, source.depositCents > 0), { id, ...rest } = source;
  return {
    invoice: { ...rest, number: '', status: 'DRAFT', issueDate: today, dueDate: isQuote ? quoteEnds(today, bookingDate) : dates.balance, depositDueDate: isQuote ? null : dates.deposit, includesGst: data.settings.gstRegistered },
    lines: lines.map(({ description, quantity, unitCents }) => ({ description, quantity, unitCents })),
  };
}
/** The invoice for an accepted quote, dated today. It can be for only [some] of the quote's bookings. */
export function invoiceFromQuote(data, quote, today, some = null) {
  const asInvoice = document => ({ ...document, kind: 'INVOICE', quoteId: quote.id });
  if (!some) return copyOf(data, asInvoice(quote), today, firstDay(data.bookingsFor(quote)), data.linesOf(quote.id));
  const form = onlyFor(data, quote, some);
  return copyOf(data, asInvoice(savedInvoice(form)), today, firstDay(some), savedLines(form));
}
/** The same client and items again, for a repeat performance or another month of lessons. */
export const repeatOf = (data, invoice, today) => copyOf(data, { ...invoice, bookingId: null, quoteId: null }, today, null, data.linesOf(invoice.id));
export const invoiceMadeFrom = (data, quote) => data.invoices.find(i => i.quoteId === quote.id) ?? null;

/** Details from Settings that a client will expect to see, for a warning before sending. */
export const missingDetails = (settings, invoice) => [
  !settings.businessName.trim() && 'business name', !settings.abn.trim() && 'ABN', !settings.paymentDetails.trim() && invoice.kind === 'INVOICE' && 'bank details',
].filter(Boolean);

/** A polite message to the client about money that is due. */
export function reminderMessage(data, summary, today) {
  const due = summary.nextDue;
  if (!due) return '';
  const part = due.isDeposit || summary.paidCents > 0, thing = due.isDeposit ? `deposit of ${asMoney(due.cents)}` : part ? `balance of ${asMoney(due.cents)}` : asMoney(due.cents);
  const verb = due.date < today ? 'was due on' : due.date === today ? 'is due today,' : 'is due on', pay = data.settings.paymentDetails.trim(), { number } = summary.invoice;
  return filled([
    greeting(data.client(summary.invoice.clientId)),
    `This is a friendly reminder that ${part ? 'the ' : ''}${thing} for invoice ${number} ${verb} ${asLongDate(due.date)}.`,
    pay && `You can pay to:\n${pay}\nReference: ${number}`,
    "If you've already paid, please ignore this message. Thank you.",
  ]).join('\n\n');
}

/** What came in during each month of a financial year, less refunds, July first. */
export function receivedByMonth(data, year) {
  const months = Array.from({ length: 12 }, (_, i) => ({ month: ((i + 6) % 12) + 1, year: i < 6 ? year - 1 : year, cents: 0 }));
  for (const { date, amountCents } of [...data.payments, ...data.otherIncome]) if (inYear(date, year)) months[(dateOf(date).month + 5) % 12].cents += amountCents;
  return months;
}

/** Everything about a quote or invoice that someone might search for. */
export function invoiceSearchText(data, summary) {
  const { invoice } = summary, total = asMoney(summary.totalCents);
  return [nameAndBusiness(data.client(invoice.clientId)), invoice.number, data.bookingsFor(invoice).map(b => `${data.titleOf(b)} ${b.venue}`).join(' '), total, total.replaceAll(',', ''), STATES[summary.state]].join(' ');
}
export const matchesSearch = (data, summary, typed) => { const text = invoiceSearchText(data, summary).toLowerCase(); return typed.toLowerCase().split(' ').every(word => text.includes(word.trim())); };

/** The lowest number that the next invoice or quote can have. It is past every one in use, because the numbers after it have to be free as well. */
export const lowestNextNumber = (data, kind) => Math.max(0, ...data.invoices.map(i => Number(new RegExp(`^${NUMBER_PREFIX[kind]}(\\d{1,8})\\b(?![-/.]\\w)`).exec(i.number)?.[1] ?? 0))) + 1;

// Money a client has already paid that their invoice no longer asks for. Putting it towards another
// invoice is stored as two payments on the same day, one taking it off and one putting it on.

export const CREDIT_METHOD = 'Credit';
/** What this invoice has been paid beyond what it asks for. A void one asks for nothing. */
export function creditOn(data, invoice) {
  if (invoice.kind !== 'INVOICE') return 0;
  const { paidCents, owingCents } = summarise(data, invoice, 0);
  return Math.max(0, invoice.status === 'VOID' ? paidCents : -owingCents);
}
/** More credit has been taken from this invoice than there was on it. */
export const isOverdrawn = (data, invoice) => { const { paidCents, owingCents } = summarise(data, invoice, 0); return invoice.status === 'VOID' ? paidCents < 0 : owingCents > 0; };
/** Money on a void invoice may be a deposit that the harpist is keeping, so only they know if it is owed. */
export const isOwedCredit = credit => credit.from.status !== 'VOID';
/** Everything a client could have put towards something else. What they are owed comes first, then the oldest. */
export const creditsFor = (data, clientId) => sorted(
  data.invoices.filter(i => i.clientId === clientId).map(from => ({ from, cents: creditOn(data, from) })).filter(c => c.cents > 0), c => !isOwedCredit(c), c => c.from.issueDate, c => c.from.id);
const canTakeCredit = (data, invoice) => invoice.kind === 'INVOICE' && (invoice.status === 'DRAFT' || invoice.status === 'SENT') && summarise(data, invoice, 0).owingCents > 0;
export const creditsToUse = (data, invoice) => (canTakeCredit(data, invoice) ? creditsFor(data, invoice.clientId).filter(c => c.from.id !== invoice.id) : []);
/** The client's other invoices with something to pay, for the credit on this one to go to. */
export const placesForCredit = (data, invoice) => (creditOn(data, invoice) === 0 ? [] : sorted(data.invoices.filter(i => i.clientId === invoice.clientId && i.id !== invoice.id && canTakeCredit(data, i)), i => i.dueDate));
/** How much would move: all of the credit, or as much as there is left to pay. */
export const creditToMove = (data, from, to) => (canTakeCredit(data, to) ? Math.min(creditOn(data, from), summarise(data, to, 0).owingCents) : 0);
/** The other half of a payment that moved credit. */
export const otherHalf = (data, payment) => (payment.creditInvoiceId === null ? null
  : data.paymentsOf(payment.creditInvoiceId).find(p => p.creditInvoiceId === payment.invoiceId && p.amountCents === -payment.amountCents && p.date === payment.date) ?? null);
/** "Credit from INV-0003" or "Moved to INV-0007". Null for money that really came in or went out. */
export function creditLabel(data, payment) {
  if (payment.creditInvoiceId === null) return null;
  const number = data.invoice(payment.creditInvoiceId)?.number ?? '';
  return payment.amountCents > 0 ? `Credit from ${number}` : `Moved to ${number}`;
}

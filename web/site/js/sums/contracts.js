/*
 * Agreements: their wording, what Harpy fills in, and which bookings each one covers. The same as
 * feature/contracts/Contracts.kt on the phone. The clauses are stored as JSON: [{heading, text}].
 */
import { MONTHS, asLongDate, asMoney, asTime, dayOf, distinct, distinctBy, filled, sorted } from '../formats.js';
import { contactOf, greeting, payerOf } from '../data.js';
import { summarise } from './billing.js';
import { allBookingsOf, madeOutTo } from './clients.js';
import { blockTime, bookingCount, isActive, startOf, timeBlock } from './planning.js';
import { STARTING_WORDING } from './starting-wording.js';
import { asDates, forBooking, kindOfEvent } from './wording.js';

export const clausesOf = stored => (stored.trim() ? JSON.parse(stored).map(c => ({ heading: c.heading ?? '', text: c.text ?? '' })) : []);
/** The phone leaves out an empty part, and compares what is stored, so this does as well. */
export const storedClauses = clauses => JSON.stringify(clauses.map(c => ({ heading: c.heading.trim() || undefined, text: c.text.trim() || undefined })).filter(c => c.heading || c.text));
/** Stands where a detail is still missing. Nobody can sign until every one is filled in. */
export const BLANK = '________';
export const blanksIn = clauses => clauses.reduce((n, c) => n + (c.text.match(/_{4,}/g)?.length ?? 0), 0);
/** The person's own wording, or the wording Harpy starts with. */
export function wordingFor(data, kind) {
  const own = data.contractWordings.find(w => w.kind === kind);
  return own ? clausesOf(own.clauses) : STARTING_WORDING[kind];
}
/** The words in brackets that can be used in the usual wording. */
export const DETAILS = ['your business', 'client', 'event', 'date', 'start time', 'finish time', 'arrival time', 'venue', 'fee and payment'];

/** [wording] with the words in brackets replaced by what is known about this booking. */
export function fillIn(data, wording, clientId, booking) {
  const together = booking ? agreedWith(data, booking) : [];
  // Left blank when the days differ, because one time can't be right for all of them.
  const same = detail => { const found = distinct(together.map(detail)); return found.length === 1 ? found[0] : ''; };
  const values = {
    'your business': data.settings.businessName.trim(), client: madeOutTo(data.client(clientId)), event: booking ? kindOfEvent(booking) : '',
    date: asDates(together.map(b => b.date)), 'start time': same(b => asTime(b.startMinute)), 'finish time': same(b => asTime(b.endMinute)),
    'arrival time': same(b => blockTime(timeBlock(b).arrive)), venue: same(b => filled([b.venue, b.address]).join(', ')),
    'fee and payment': paymentText(data, booking ? priceFor(data, booking, clientId) : null, booking?.feeCents ?? null, together.length),
  };
  return wording.map(c => ({ ...c, text: c.text.replace(/\[([^[\]]+)]/g, (whole, name) => { const value = values[name.toLowerCase()]; return value === undefined ? whole : value || BLANK; }) }));
}
const best = (list, better) => list.reduce((top, item) => (top === null || better(item, top) ? item : top), null);
/** The invoice for the booking, or its quote if there is no invoice yet. Without one of its own, an event goes by the one that covers the most others with it. */
function priceFor(data, booking, clientId) {
  // Whoever booked can agree to a price that somebody else pays.
  const both = [contactOf(booking), payerOf(booking)], isTheirs = i => i.clientId === clientId || (both.includes(clientId) && both.includes(i.clientId));
  const priced = data.invoicesCovering(booking.id).filter(i => isTheirs(i) && i.status !== 'VOID' && i.status !== 'DECLINED');
  const shared = i => data.bookingsOn(i.id).length > 1, newer = (a, b) => (a.kind === b.kind ? a.id > b.id : a.kind === 'INVOICE');
  const own = best(priced.filter(i => !shared(i)), newer);
  if (own || booking.type === 'LESSON') return own;
  const covers = i => data.bookingsOn(i.id).filter(isActive).length;
  return best(priced.filter(shared), (a, b) => (covers(a) === covers(b) ? newer(a, b) : covers(a) > covers(b)));
}
/** The bookings that one agreement is for: this one, and any others with the same price that are going ahead. */
export function agreedWith(data, booking) {
  const contact = contactOf(booking), price = contact === null ? null : priceFor(data, booking, contact);
  // Whoever pays can be paying for what other people booked as well.
  const shared = price ? data.bookingsOn(price.id).filter(b => price.clientId === contact || contactOf(b) === contact) : [];
  return sorted(distinctBy([booking, ...shared.filter(b => isActive(b) && b.type !== 'LESSON')], b => b.id), startOf);
}
/** The bookings that a contract covers. Others agreed with its own only count while it gives their dates. */
export function bookingsUnder(data, contract) {
  const booking = data.booking(contract.bookingId);
  if (!booking) return [];
  const dates = datesIn(contract);
  return agreedWith(data, booking).filter(b => b.id === booking.id || dates.has(b.date));
}
/** Goes by the quote or invoice, or by the [agreed] fee on the booking until there is one. */
function paymentText(data, price, agreed, days) {
  if (!price) return `The fee is ${agreed === null ? BLANK : asMoney(agreed)}, due by ${BLANK}.`;
  const total = summarise(data, price, price.issueDate).totalCents, fee = `The fee is ${asMoney(total)}${price.includesGst ? ', including GST' : ''}`, dates = days > 1 ? 'dates' : 'date';
  const deposit = price.depositCents, balance = asMoney(total - deposit);
  if (deposit > 0 && price.depositDueDate !== null) return `${fee}. A deposit of ${asMoney(deposit)} is due by ${asLongDate(price.depositDueDate)} to hold the ${dates}. The balance of ${balance} is due by ${asLongDate(price.dueDate)}.`;
  if (deposit > 0) return `${fee}. A deposit of ${asMoney(deposit)} holds the ${dates}. The balance of ${balance} is due by the date on the invoice.`;
  return price.kind === 'QUOTE' ? `${fee}, due by the date on the invoice.` : `${fee}, due by ${asLongDate(price.dueDate)}.`;
}
export const kindFor = booking => (booking?.type === 'LESSON' ? 'LESSONS' : 'PERFORMANCE');
export function newContract(data, { bookingId = null, clientId = null }, today) {
  const booking = data.booking(bookingId);
  const contract = {
    clientId: (booking && contactOf(booking)) ?? data.client(clientId)?.id ?? null, bookingId: booking?.id ?? null, kind: kindFor(booking), status: 'DRAFT', date: today, clauses: '',
    signerName: '', signature: '', signedDate: null, signedMinute: 0, harpistName: '', harpistSignature: '',
  };
  return { ...contract, clauses: draftClauses(data, contract) };
}
/** The usual wording for this contract's kind, filled in from its client and booking. */
export const draftClauses = (data, contract) => storedClauses(fillIn(data, wordingFor(data, contract.kind), contract.clientId, data.booking(contract.bookingId)));

const escaped = text => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
/**
 * A contract with what Harpy filled in from [before] now filled in from these records, or null if that
 * changes nothing or it is signed. In lines the harpist has reworded, only the booking's date and the client's name change.
 * [was] is the booking it was written from, when that is another one, and [to] is the client it is for from now on.
 */
export function refilled(data, contract, before, was = contract.bookingId, to = contract.clientId) {
  if (contract.status !== 'DRAFT') return null;
  const lines = wordingFor(data, contract.kind).flatMap(c => c.text.split('\n')).map(text => ({ heading: '', text }));
  const fill = (records, clientId, bookingId) => fillIn(records, lines, clientId, records.booking(bookingId)).map(c => c.text);
  const old = fill(before, contract.clientId, was), now = fill(data, to, contract.bookingId),
    // The fee stays if whoever had the booking before is still the one paying it.
    changes = new Map(old.flatMap((text, i) => (text.trim() && (to === contract.clientId || !now[i].includes(BLANK)) ? [[text, now[i]]] : [])));
  const day = before.booking(was)?.date, client = before.client(contract.clientId), words = new Map(day === undefined ? [] : [[asLongDate(day), asLongDate(data.booking(contract.bookingId).date)]]);
  // A client who is only called May would be mistaken for the month. A business can have been added since this was written, so their own name counts too.
  if (to !== contract.clientId && client) for (const name of sorted([madeOutTo(client), client.name.trim()], n => -n.length)) if (name && !MONTHS.includes(name)) words.set(name, madeOutTo(data.client(to)));
  if ([...changes, ...words].every(([a, b]) => a === b)) return to === contract.clientId ? null : { ...contract, clientId: to };
  // A whole line is tried before the words inside it, so a payment date that isn't moving is left alone.
  const either = new RegExp([...[...changes.keys()].map(t => `^${escaped(t)}$`), ...[...words.keys()].map(t => `(?<![\\p{L}\\p{N}_])${escaped(t)}(?![\\p{L}\\p{N}_])`)].join('|'), 'gmu');
  const clauses = storedClauses(clausesOf(contract.clauses).map(c => ({ ...c, text: c.text.replace(either, found => changes.get(found) ?? words.get(found) ?? found) })));
  return to === contract.clientId && clauses === storedClauses(clausesOf(contract.clauses)) ? null : { ...contract, clientId: to, clauses };
}

const DATES = new RegExp(`\\b(\\d{1,2}(?:(?:, | and )\\d{1,2})*) (${MONTHS.join('|')})\\b(?: (\\d{4})\\b)?`, 'g');
/** Every day that a contract gives, including the ones in "5, 12 and 19 March, 2 April 2027", where the year is only at the end. */
function datesIn(contract) {
  const days = new Set();
  for (const { text } of clausesOf(contract.clauses)) {
    let year = null;
    for (const [, numbers, month, own] of [...text.matchAll(DATES)].reverse()) {
      if (own) year = Number(own);
      if (year !== null) for (const day of numbers.match(/\d+/g)) days.add(dayOf(year, MONTHS.indexOf(month) + 1, Number(day)));
    }
  }
  return days;
}
/** Whether the booking is on a day that its contract doesn't mention, though it mentions others. Only for bookings still to come. */
export function missesDate(data, contract, today) {
  const booking = data.booking(contract.bookingId);
  if (!booking || contract.status === 'CANCELLED' || booking.status === 'CANCELLED' || booking.date < today) return false;
  if (!wordingFor(data, contract.kind).some(c => c.text.toLowerCase().includes('[date]'))) return false;
  const dates = datesIn(contract);
  return dates.size > 0 && !dates.has(booking.date);
}
/** Days still to come that an unsigned contract gives, though everything this client had on them is cancelled. */
export function cancelledDates(data, contract, today) {
  if (contract.status !== 'DRAFT') return [];
  return [...datesIn(contract)].filter(d => d >= today).sort((a, b) => a - b).filter(day => {
    const theirs = allBookingsOf(data, contract.clientId).filter(b => b.date === day);
    return theirs.length > 0 && !theirs.some(isActive);
  });
}
/** What is on file for a booking, for a one-line summary. The newest that wasn't cancelled counts, or one that covers it with others. */
export function contractFor(data, bookingId) {
  const newest = contracts => best(contracts.filter(c => c.status !== 'CANCELLED'), (a, b) => a.id > b.id);
  return newest(data.contractsFor(bookingId)) ?? newest(contractsCovering(data, bookingId));
}
/** Contracts that give this booking's date, whether they were written from it or from another agreed with it. */
export function contractsCovering(data, bookingId) {
  const booking = data.booking(bookingId), others = booking ? agreedWith(data, booking).flatMap(b => data.contractsFor(b.id)) : [];
  return distinct([...data.contractsFor(bookingId), ...others.filter(c => bookingsUnder(data, c).some(b => b.id === bookingId))]);
}
export const signedText = contract => (contract.signedDate === null ? ''
  : contract.signature ? `Signed on screen, ${asLongDate(contract.signedDate)} at ${asTime(contract.signedMinute)}` : `Signed on paper, ${asLongDate(contract.signedDate)}`);
export function contractMessage(data, contract) {
  const under = bookingsUnder(data, contract), about = under.length > 1 ? ` for ${bookingCount(under)}` : forBooking(data, under[0], contract.clientId);
  const body = contract.status === 'SIGNED' ? `Thank you for signing. Here is your copy of our agreement${about}.`
    : `Here is our agreement${about}. Please read it and let me know if you have any questions. If you're happy with it, sign it and send me a copy, or we can sign it together when we meet.`;
  return `${greeting(data.client(contract.clientId))}\n\n${body}`;
}
export const NOT_LEGAL_ADVICE = 'This wording is a starting point, not legal advice. Change it to suit how you work, and have a lawyer check it before you rely on it.';

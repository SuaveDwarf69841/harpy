/*
 * The "Needs attention" list on Home, packing, and search. The same as feature/reminders/ReminderRules.kt
 * and feature/search/Search.kt on the phone. Each thing to look at is {title, detail, route, urgent}.
 */
import { DAY, asLongDate, asMoney, asShortDate, inSentence, lower, sorted, sum } from '../formats.js';
import { BOOKING_STATUSES, categoryName, harpName, searchable, typeName } from '../words.js';
import { invoiceSearchText, lessonsWaiting, needsInvoice, summarise, unpaidInvoices } from './billing.js';
import { jobsFor, statusText } from './care.js';
import { toFollowUp } from './followups.js';
import { gigAttention } from './gigs.js';
import { departure, isActive, lessonCount, startOf, tellSummary, tellTitle, timeBlock, toTellAbout } from './planning.js';
import { GST_THRESHOLD_CENTS, basToLodge, gstTurnover } from './tax.js';
import { asDates } from './wording.js';

const DUE_SOON_DAYS = 3, MOST_PAYMENTS = 4, NOT_INVOICED_DAYS = 14;

export function packingProgress(data, bookingId) {
  const items = data.packingFor(bookingId), total = items.length, packed = items.filter(i => i.packed).length, isDone = total > 0 && packed === total;
  return { packed, total, isDone, text: total === 0 ? 'Nothing on the list' : isDone ? 'All packed' : packed === 0 ? 'Nothing packed yet' : `${packed} of ${total} packed` };
}
export const usualItems = settings => settings.packingTemplate.split('\n').map(i => i.trim()).filter(Boolean);
/** Things on the usual list that this booking's list doesn't have. */
export function usualItemsMissing(data, bookingId) {
  const have = new Set(data.packingFor(bookingId).map(i => i.label.trim().toLowerCase()));
  return usualItems(data.settings).filter(i => !have.has(i.toLowerCase()));
}
/** An enquiry may not go ahead, and a lesson may have moved to the harpist's own home since its list was made. */
const stillToPack = (data, b) => { const p = packingProgress(data, b.id); return p.total > 0 && !p.isDone && b.status === 'CONFIRMED' && (b.type !== 'LESSON' || b.travelMinutes > 0); };
const nameOf = (data, id) => data.client(id)?.name.trim() || 'A client';

/** Most pressing first. */
export function needsAttention(data, today, minute) {
  const from = today * DAY + minute, leaving = sorted(data.bookings.filter(b => isActive(b) && b.status !== 'COMPLETED' && Math.abs(b.date - today) < 4), b => timeBlock(b).leave)
    .filter(b => { const { leave } = timeBlock(b); return leave >= from && leave < (today + 2) * DAY && stillToPack(data, b); })
    .map(b => ({ title: `Pack for ${data.titleOf(b)}`, detail: `${packingProgress(data, b.id).text}. ${departure(b, today)}.`, route: `packing/${b.id}`, urgent: timeBlock(b).leave < (today + 1) * DAY }));

  const payments = unpaidInvoices(data, today).filter(s => s.nextDue.date <= today + DUE_SOON_DAYS), shown = payments.length <= MOST_PAYMENTS ? payments : payments.slice(0, MOST_PAYMENTS - 1), rest = payments.slice(shown.length);
  const due = shown.map(s => {
    const { cents, date, isDeposit } = s.nextDue, { number, clientId, id } = s.invoice;
    const when = date === today ? 'is due today' : date === today + 1 ? 'is due tomorrow' : `${date < today ? 'was' : 'is'} due ${asShortDate(date, today)}`;
    return { title: `${nameOf(data, clientId)} owes ${isDeposit ? `a ${asMoney(cents)} deposit` : asMoney(cents)}`, detail: `${number} ${when}`, route: `invoice/${id}`, urgent: s.state === 'OVERDUE' };
  });
  const more = rest.length ? [{ title: `${rest.length} more payments due`, detail: `${asMoney(sum(rest, s => s.nextDue.cents))} altogether`, route: 'money', urgent: rest.some(s => s.state === 'OVERDUE') }] : [];

  const notInvoiced = sorted(data.bookings.filter(b => isActive(b) && b.status !== 'ENQUIRY' && b.date >= today - NOT_INVOICED_DAYS && b.date < today && needsInvoice(data, b)), b => b.date)
    .map(b => ({ title: `No invoice yet for ${data.titleOf(b)}`, detail: `Played ${inSentence(b.date, today)}`, route: `invoice/new?booking=${b.id}` }));
  const ending = data.invoices.filter(i => i.kind === 'QUOTE' && i.status === 'SENT' && i.dueDate >= today && i.dueDate <= today + DUE_SOON_DAYS), endingIds = new Set(ending.map(i => i.id));
  const quotes = sorted(ending, i => i.dueDate).map(i => ({ title: `${i.number} for ${nameOf(data, i.clientId)} is about to expire`, detail: `Last day is ${inSentence(i.dueDate, today)}`, route: `invoice/${i.id}` }));

  // Never urgent: a harp that is overdue for regulation still plays tonight.
  const care = data.harps().flatMap(harp => jobsFor(data, harp.id, today).filter(s => s.needsAttention).map(status => (status.state === 'VISIT_PASSED'
    ? { title: `Did the visit for ${harp.name} go ahead?`, detail: `${status.job.title} ${lower(statusText(status, today))}`, route: `harp/${harp.id}` }
    : { title: `${status.job.title} for ${harp.name}`, detail: statusText(status, today), route: `harp/${harp.id}` })));

  const gigs = gigAttention(data, today), urgent = list => list.filter(a => a.urgent), soon = list => list.filter(a => !a.urgent);
  return [
    ...urgent(leaving), ...urgent(gigs), ...urgent(due), ...soon(leaving), ...soon(gigs), ...soon(due), ...more, ...notInvoiced,
    lessonAttention(data, today), ...quotes, ...care, basAttention(data, today), gstAttention(data, today), followUpAttention(data, today, endingIds),
  ].filter(Boolean);
}
/** One line for everyone, because lessons are usually all billed at once. */
function lessonAttention(data, today) {
  const waiting = lessonsWaiting(data, today), [only] = waiting;
  if (!only) return null;
  if (waiting.length > 1) return { title: `${lessonCount(sum(waiting, w => w.lessons.length))} to invoice`, detail: `For ${waiting.length} clients, the first from ${asShortDate(only.lessons[0].date, today)}`, route: 'lessons-to-bill' };
  return { title: `${lessonCount(only.lessons.length)} to invoice for ${only.client.name}`, detail: asDates(only.lessons.map(l => l.date)), route: `invoice/new?client=${only.client.id}&toBill=1` };
}
/** Harpy can't know whether it has been lodged, so this only says when it is due. */
function basAttention(data, today) {
  const bas = basToLodge(data, today);
  return bas && { title: `Activity statement due ${inSentence(bas.quarter.dueDay, today)}`, detail: `GST for ${bas.quarter.label}`, route: 'tax' };
}
function gstAttention(data, today) {
  const turnover = gstTurnover(data, today), limit = asMoney(GST_THRESHOLD_CENTS);
  if (turnover?.level === 'NEAR') return { title: 'Getting close to the GST limit', detail: `${asMoney(turnover.highestCents)} of ${limit} in 12 months`, route: 'tax' };
  if (turnover?.level === 'REACHED') return { title: 'You may need to register for GST', detail: `Your sales have reached ${limit} in 12 months. See Tax for what to do.`, route: 'tax', urgent: true };
  return null;
}
/** One line however many there are, because none of them is urgent. A quote about to expire is already listed. */
function followUpAttention(data, today, ending) {
  const items = [...toTellAbout(data, today).map(t => ({ title: tellTitle(t), detail: tellSummary(t) })), ...toFollowUp(data, today).filter(i => !(i.kind === 'QUOTE' && ending.has(i.recordId)))];
  if (!items.length) return null;
  return items.length === 1 ? { title: items[0].title, detail: items[0].detail, route: 'follow-ups' } : { title: `${items.length} clients to write to`, detail: 'Messages are ready for you to check and send', route: 'follow-ups' };
}

/**
 * Makes a search over every record, with its words ready to look through. What comes back has every
 * word that was typed, in any order: "hotel november" finds what was played at a hotel in any November.
 */
export function searchIndex(data, today) {
  const index = (list, text) => list.map(item => ({ item, words: searchable(text(item)) })), money = cents => `${asMoney(cents)} ${asMoney(cents).replaceAll(',', '')}`, clientName = id => data.client(id)?.name ?? '';
  const ordered = sorted(data.bookings, startOf), lists = {
    clients: index(data.clients, c => `${c.name} ${c.greetingName} ${c.businessName} ${c.phone} ${c.phone.replace(/\D/g, '')} ${c.abn} ${c.abn.replace(/\D/g, '')} ${c.email} ${c.invoiceEmail} ${c.address} ${c.invoiceAddress} ${c.notes}`),
    students: index(data.students, s => `${s.name} ${clientName(s.clientId)} ${s.level}`),
    // What is coming up, soonest first, and then back through the past.
    bookings: index([...ordered.filter(b => b.date >= today), ...ordered.filter(b => b.date < today).reverse()],
      b => `${data.titleOf(b)} ${typeName(b)} ${clientName(b.clientId)} ${b.venue} ${b.address} ${b.genres} ${b.notes} ${asLongDate(b.date)} ${BOOKING_STATUSES[b.status]} ${harpName(b) ?? ''} ${data.packageOf(b)?.name ?? ''}`),
    invoices: index(data.invoices.map(i => summarise(data, i, today)), s => `${invoiceSearchText(data, s)} ${asLongDate(s.invoice.issueDate)}`),
    songs: index(data.songs, s => `${s.title} ${s.composer} ${s.tags} ${s.notes}`),
    expenses: index(data.expenses, e => `${e.supplier} ${categoryName(e)} ${e.notes} ${money(e.amountCents)} ${asLongDate(e.date)}`),
  };
  return typed => {
    const wanted = searchable(typed).split(/\s+/).filter(Boolean);
    // One letter is in nearly everything.
    if (wanted.join('').length < 2) return null;
    return Object.fromEntries(Object.entries(lists).map(([name, list]) => [name, list.filter(e => wanted.every(w => e.words.includes(w))).map(e => e.item)]));
  };
}

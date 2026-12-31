/*
 * Which clients are worth writing to, and what to say. Nothing is ever sent from here: the harpist
 * reads and sends each message. Funerals are left out of all of it. The same as feature/followups on
 * the phone.
 */
import { asLongDate, asRelativeDate, asShortDate, asTime, dateOf, filled, groupBy, least, most, plusYears, sorted, upper, weekday } from '../formats.js';
import { genreNames } from '../words.js';
import { greeting } from '../data.js';
import { blockTime, clock, playingTimes, timeBlock, what } from './planning.js';
import { forBooking, forWhat, isForOthers, kindOfEvent, ownName, whose } from './wording.js';

export const QUIET_DAYS = 7;
const letter = (data, clientId, body) => `${greeting(data.client(clientId))}\n\n${body}`;
const nameOf = (data, clientId) => data.client(clientId)?.name.trim() || 'a client';
/** A run of bookings counts once, by the picked one. */
const oncePerRun = (bookings, pick) => [...groupBy(bookings, b => b.seriesId ?? `alone ${b.id}`).values()].map(pick);

/** Everything to follow up, the most pressing kind first. doneUntil is when to bring it up again once it has been dealt with, or null for never. */
export function toFollowUp(data, today) {
  const { followQuiet, followDetails, followThanks, followAnniversaries } = data.settings, answered = new Map(data.followUps.map(f => [`${f.kind}|${f.recordId}`, f]));
  return [
    ...(followQuiet ? [...quietEnquiries(data, today), ...quietQuotes(data, today)] : []),
    ...(followDetails ? detailsToCheck(data, today) : []), ...(followThanks ? thanks(data, today) : []), ...(followAnniversaries ? anniversaries(data, today) : []),
  ].filter(item => { const answer = answered.get(`${item.kind}|${item.recordId}`); return !answer || (answer.nextOn !== null && answer.nextOn <= today); });
}
export const doneWith = item => ({ kind: item.kind, recordId: item.recordId, nextOn: item.doneUntil });
/** A week is too long to wait when the wedding is that close. */
export const askLater = (item, today) => ({ kind: item.kind, recordId: item.recordId, nextOn: today + (item.kind === 'DETAILS' ? 1 : QUIET_DAYS) });
export const stopAsking = item => ({ kind: item.kind, recordId: item.recordId, nextOn: null });

/** Once a quote has gone out, the quote is what to ask about. */
function quietEnquiries(data, today) {
  const open = data.bookings.filter(b => b.status === 'ENQUIRY' && b.type !== 'FUNERAL' && b.clientId !== null && b.date >= today);
  return sorted(oncePerRun(open, run => least(run, b => b.date))
    .filter(b => b.addedOn !== null && b.addedOn <= today - QUIET_DAYS && !data.invoicesCovering(b.id).some(i => i.kind === 'QUOTE' && i.status === 'SENT' && i.dueDate >= today)), b => b.date)
    .map(b => {
      const lesson = b.type === 'LESSON', about = lesson ? ' about harp lessons' : ` about harp music${forBooking(data, b, b.clientId)}`;
      return {
        kind: 'ENQUIRY', recordId: b.id, clientId: b.clientId, title: `No answer yet from ${nameOf(data, b.clientId)}`,
        detail: `${data.titleOf(b)}, ${asShortDate(b.date, today)}. Enquiry added ${asShortDate(b.addedOn, today)}.`, subject: lesson ? 'Harp lessons' : `Harp music for ${asLongDate(b.date)}`,
        message: letter(data, b.clientId, `I'm just checking in${about}. Would you still like to go ahead? I'm happy to answer any questions.`), doneUntil: today + QUIET_DAYS,
      };
    });
}
function quietQuotes(data, today) {
  const open = data.invoices.filter(i => i.kind === 'QUOTE' && i.status === 'SENT' && i.issueDate <= today - QUIET_DAYS && i.dueDate >= today);
  return sorted(open.filter(q => { const of = data.bookingsFor(q); return !of.length || of.some(b => b.status !== 'CANCELLED' && b.type !== 'FUNERAL' && b.date >= today); }), q => q.dueDate).map(q => ({
    kind: 'QUOTE', recordId: q.id, clientId: q.clientId, title: `No answer yet from ${nameOf(data, q.clientId)}`,
    detail: `Quote ${q.number} was sent ${asShortDate(q.issueDate, today)}. Valid until ${asShortDate(q.dueDate, today)}.`, subject: `Quote ${q.number}`,
    message: letter(data, q.clientId, `I'm just checking that you received my quote${forWhat(data, q)}. It's valid until ${asLongDate(q.dueDate)}. Please let me know if you'd like to go ahead, or if you have any questions.`),
    doneUntil: today + QUIET_DAYS,
  }));
}
/** A week before, so there is still time to sort out a door code or a missing song. A regular booking is only checked before its first day. */
function detailsToCheck(data, today) {
  const real = data.bookings.filter(b => b.type !== 'LESSON' && b.type !== 'FUNERAL' && b.status !== 'CANCELLED');
  return sorted(oncePerRun(real, run => least(run, b => b.date)).filter(b => b.status === 'CONFIRMED' && b.clientId !== null && b.date - today >= 2 && b.date - today <= 7), b => b.date).map(b => ({
    kind: 'DETAILS', recordId: b.id, clientId: b.clientId, title: `Check the details with ${nameOf(data, b.clientId)}`, detail: `${data.titleOf(b)}, ${asShortDate(b.date, today)}`,
    subject: detailsSubject(data, b), message: letter(data, b.clientId, detailsText(data, b)), doneUntil: null,
  }));
}
export const detailsSubject = (data, b) => `${b.type === 'WEDDING' ? `${upper(whose(data, b, b.clientId))} wedding` : b.type === 'FUNERAL' ? 'The funeral' : kindOfEvent(b)} on ${asLongDate(b.date)}`;
/** What the harpist has written down for the day, and then a question about anything that is still missing. */
export function detailsText(data, b) {
  const music = filled(data.setListFor(b.id).map(i => i.title)), place = filled([b.venue, b.address]).join(', ');
  const known = [
    ['Where', place],
    ['When I\'ll arrive', b.setupMinutes > 0 ? `${clock(b, timeBlock(b).arrive)}, to set up` : ''],
    ['When I\'ll play', playingTimes(b)],
    ['Getting the harp in', b.accessNotes.trim()],
    ['Details', b.runningOrder.trim()],
    ['Genre of music', genreNames(b)],
    ['Music', music.join('\n')],
  ].filter(([, text]) => text).map(([label, text]) => (text.includes('\n') ? `${label}:\n${text}` : `${label}: ${text}`)).join('\n\n');
  const missing = [
    !place && 'where it is', !b.accessNotes.trim() && 'the best way to bring the harp in, and where I can park',
    // Few other events have one worth asking for.
    !b.runningOrder.trim() && b.type === 'WEDDING' && 'the order of the day', !music.length && (genreNames(b) ? "any pieces you'd especially like" : "any music you'd like"),
  ].filter(Boolean);
  const ask = !missing.length ? 'Please let me know if anything has changed.'
    : missing.length === 1 ? `Could you also tell me ${missing[0]}? And please let me know if anything has changed.`
      : `Could you also tell me:\n${missing.map(m => `- ${m}`).join('\n')}\n\nAnd please let me know if anything has changed.`;
  const opening = b.type === 'WEDDING' ? `I'm looking forward to playing at ${whose(data, b, b.clientId)} wedding` : b.type === 'FUNERAL' ? "I'll be playing at the funeral" : `I'm looking forward to playing for ${ownName(b) || 'you'}`;
  return `${opening} on ${weekday(b.date)} ${asLongDate(b.date)}. Here is what I have written down.\n\n${known}\n\n${ask}`;
}
/** One message to each client, about the last thing the harpist played for them. */
function thanks(data, today) {
  const played = data.bookings.filter(b => b.clientId !== null && b.type !== 'LESSON' && b.type !== 'FUNERAL' && (b.status === 'CONFIRMED' || b.status === 'COMPLETED'));
  const recent = oncePerRun(played, run => most(run, b => b.date)).filter(b => today - b.date >= 2 && today - b.date <= 30);
  return sorted([...groupBy(recent, b => b.clientId).values()].map(of => most(of, b => b.date)), b => -b.date).map(b => {
    const where = b.venue.trim() ? ` at ${b.venue.trim()}` : '', link = data.settings.reviewLink.trim(), forOthers = isForOthers(data, b);
    const opening = forOthers ? `Thank you for having me play at the wedding${where}.` : b.type === 'WEDDING' ? `Congratulations again, and thank you for having me play at your wedding${where}.` : `Thank you for having me play${where}.`;
    return {
      kind: 'THANKS', recordId: b.id, clientId: b.clientId, title: `Thank ${nameOf(data, b.clientId)}`, detail: `${data.titleOf(b)}, ${asShortDate(b.date, today)}`, subject: 'Thank you',
      message: letter(data, b.clientId, `${opening} I hope ${forOthers ? 'everyone' : 'you'} enjoyed the day.${link ? `\n\nIf you have a moment, a short review would mean a lot to me:\n${link}` : ''}`), doneUntil: null,
    };
  });
}
function anniversaries(data, today) {
  const found = data.bookings.filter(b => b.type === 'WEDDING' && b.clientId !== null && b.status !== 'CANCELLED' && b.status !== 'ENQUIRY' && !isForOthers(data, b)).flatMap(b => {
    // The next one, which is the wedding day itself in the year of the wedding.
    const apart = dateOf(today).year - dateOf(b.date).year, years = [apart, apart + 1].find(n => n >= 1 && plusYears(b.date, n) >= today);
    const day = years === undefined ? Infinity : plusYears(b.date, years);
    if (day - today > 7) return [];
    const nth = ordinal(years), venue = b.venue.trim();
    return [{
      day, kind: 'ANNIVERSARY', recordId: b.id, clientId: b.clientId, title: `${upper(nth)} wedding anniversary, ${nameOf(data, b.clientId)}`,
      detail: filled([asRelativeDate(day, today), venue]).join(', '), subject: 'Happy anniversary',
      message: letter(data, b.clientId, `Happy ${nth} anniversary! It was lovely to play at your wedding${venue ? ` at ${venue}` : ''}, and I hope you have a wonderful day.`), doneUntil: day + 1,
    }];
  });
  return sorted(found, i => i.day);
}
function ordinal(n) {
  if (n <= 10) return ['first', 'second', 'third', 'fourth', 'fifth', 'sixth', 'seventh', 'eighth', 'ninth', 'tenth'][n - 1];
  return `${n}${n % 100 >= 11 && n % 100 <= 13 ? 'th' : ['th', 'st', 'nd', 'rd'][n % 10] ?? 'th'}`;
}

// Messages about a booking that are there whenever the harpist wants one, already written.

/** What there is to send about a booking, each with what to call it, what it says and its words. now is in minutes since 1970, like a time block. */
export function readyMessages(data, booking, now) {
  if (booking.status !== 'CONFIRMED' || !data.client(booking.clientId) || now >= timeBlock(booking).start) return [];
  return [onMyWay(data, booking, now), booking.type === 'LESSON' ? lessonReminder(data, booking) : {
    label: 'Check the details', detail: 'Sends what you have written down, and asks for what’s missing', subject: detailsSubject(data, booking), text: letter(data, booking.clientId, detailsText(data, booking)),
  }].filter(Boolean);
}
/** From a couple of hours before it is time to leave until the harpist should have started. */
export function onMyWay(data, booking, now) {
  const block = timeBlock(booking);
  if (booking.status !== 'CONFIRMED' || !data.client(booking.clientId) || booking.travelMinutes === 0 || now < block.leave - 120 || now >= block.start) return null;
  // To the next five minutes, because nobody can promise the traffic.
  const there = Math.floor((now + booking.travelMinutes + 4) / 5) * 5, late = there > block.arrive + 10, at = blockTime(there);
  return {
    label: 'Say you’re on your way', detail: late ? `Says sorry, you’re running late and should be there at about ${at}` : `Says you should be there at about ${at}`, subject: 'On my way',
    text: letter(data, booking.clientId, late ? `I'm sorry, I'm running late. I'm on my way now, and should be there at about ${at}.` : `I'm on my way, and should be there at about ${at}.`),
  };
}
const lessonReminder = (data, b) => ({
  label: 'Send a reminder', detail: 'Says when the lesson is', subject: `Harp lesson on ${asLongDate(b.date)}`,
  text: letter(data, b.clientId, `This is a reminder of ${what(data, b)} on ${weekday(b.date)} ${asLongDate(b.date)} at ${asTime(b.startMinute)}${b.venue.trim() ? `, at ${b.venue.trim()}` : ''}. If that no longer suits you, please let me know as soon as you can.`),
});

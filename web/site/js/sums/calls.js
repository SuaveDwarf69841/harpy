/*
 * How many calls a quote or invoice is for, and the times on the day. The same as
 * feature/invoices/CallsAndTimes.kt on the phone. A call is one time the harpist was wanted: a
 * rehearsal, a show or something else. None of this changes the price.
 */
import { DAY, asSentence, asTime, count, mod } from '../formats.js';
import { startOf } from './planning.js';

/** The sets, each {start, end}. An end at or before the start is after midnight, and the same time means nobody has said. */
export const setsOf = invoice => [...invoice.setTimes.matchAll(/(\d{1,4})-(\d{1,4})/g)].map(([, start, end]) => ({ start: Number(start), end: Number(end) }));
/** As they are kept: "1080-1125,1170-1215". */
export const storedSets = sets => sets.map(s => `${s.start}-${s.end}`).join(',');
const setText = ({ start, end }) => asTime(start) + (end === start ? '' : ` to ${asTime(end)}`);

/** "3 rehearsals", or "8 (3 rehearsals and 5 shows)" when there is more than one kind. */
export function callsText({ rehearsals, shows, otherCalls, otherCallsName }) {
  const other = otherCallsName.trim();
  const kinds = [rehearsals > 0 && count(rehearsals, 'rehearsal', 'rehearsals'), shows > 0 && count(shows, 'show', 'shows'), otherCalls > 0 && count(otherCalls, other || 'other call', other || 'other calls')].filter(Boolean);
  return kinds.length < 2 ? kinds.join('') : `${rehearsals + shows + otherCalls} (${asSentence(kinds)})`;
}
function timeFacts(invoice) {
  const { callMinute, soundCheckMinute } = invoice, sets = setsOf(invoice);
  return [callMinute !== null && ['Call time', asTime(callMinute)], soundCheckMinute !== null && ['Sound check', asTime(soundCheckMinute)], sets.length > 0 && [sets.length > 1 ? 'Set times' : 'Set time', sets.map(setText).join('\n')]].filter(Boolean);
}
/** What the client sees of it, as [label, value]. */
export const workFacts = invoice => [...(callsText(invoice) ? [['Calls', callsText(invoice)]] : []), ...timeFacts(invoice)];
/** "call time 2:00 pm, set times 3:00 pm to 3:45 pm and 4:00 pm to 5:00 pm" */
export const timesInSentence = invoice => timeFacts(invoice).map(([label, value]) => `${label.toLowerCase()} ${value.replaceAll('\n', ' and ')}`).join(', ');

/**
 * The times once the booking they were for has changed. They all move with the start of it. If the
 * first set wasn't when the booking started they are the harpist's own, and stay.
 */
export function followingTimes(invoice, before, after) {
  const sets = setsOf(invoice), moved = minute => (minute === null ? null : mod(minute + after.startMinute - before.startMinute, DAY));
  if (sets[0]?.start !== before.startMinute) return invoice;
  return {
    ...invoice, callMinute: moved(invoice.callMinute), soundCheckMinute: moved(invoice.soundCheckMinute),
    setTimes: storedSets(sets.map((s, i) => ({ start: moved(s.start), end: i === sets.length - 1 && s.end === before.endMinute ? after.endMinute : moved(s.end) }))),
  };
}

// What to start each one from

const USUALLY_EARLY = 60, BETWEEN_SETS = 15;
/** What it is for, or the first of several. Without one, the afternoon that a new booking starts with. */
const bookingFor = (data, { invoice, covers }) => [invoice.bookingId, ...covers].map(id => data.booking(id)).filter(Boolean).reduce((first, b) => (first && startOf(first) <= startOf(b) ? first : b), null)
  ?? { startMinute: 15 * 60, endMinute: 17 * 60, setupMinutes: 0 };
export const likelyCall = (data, form) => { const b = bookingFor(data, form); return mod(b.startMinute - (b.setupMinutes || USUALLY_EARLY), DAY); };
export const likelySoundCheck = (data, form) => mod(bookingFor(data, form).startMinute - USUALLY_EARLY / 2, DAY);
/** The first set is the booking itself. Another follows a short break, and is as long as the one before it. */
export function nextSet(data, form) {
  const last = setsOf(form.invoice).at(-1);
  if (!last) { const b = bookingFor(data, form); return { start: b.startMinute, end: b.endMinute }; }
  const start = mod(last.end + BETWEEN_SETS, DAY);
  return { start, end: mod(start + mod(last.end - last.start, DAY), DAY) };
}

/*
 * When things happen: how long a booking takes, what clashes, runs of bookings, time off, and what
 * a client hasn't been told. The same as domain/Schedule.kt and feature/bookings on the phone.
 */
import { DAY, asDuration, asLongDate, asShortDate, asTime, by, dateOf, distinctBy, filled, groupBy, mod, shortMonth, shortWeekday, sorted, weekday } from '../formats.js';
import { ownWords } from '../words.js';
import { greeting, signOff } from '../data.js';
import { whose, yourEvent } from './wording.js';

const LESSON_MINUTES = 45, EVENT_MINUTES = 120;

/** The whole block a booking takes, in minutes since 1970, local time. */
export function timeBlock(booking) {
  const start = booking.date * DAY + booking.startMinute;
  const end = booking.date * DAY + booking.endMinute + (booking.endMinute <= booking.startMinute ? DAY : 0);
  return { leave: start - booking.setupMinutes - booking.travelMinutes, arrive: start - booking.setupMinutes, start, end, home: end + booking.travelMinutes };
}
const overlaps = (a, b) => a.leave < b.home && b.leave < a.home;
export const blockTime = minutes => asTime(minutes);
export const dayOfBlock = minutes => Math.floor(minutes / DAY);
export const startOf = booking => timeBlock(booking).start;
export const isActive = booking => booking.status !== 'CANCELLED';
export const playingMinutes = booking => { const { start, end } = timeBlock(booking); return end - start; };
/** "3:00 pm to 5:30 pm". */
export const playingTimes = booking => { const { start, end } = timeBlock(booking); return `${blockTime(start)} to ${blockTime(end)}`; };
/** Clock time of a block value, with the weekday added when it is not the booking's own day. */
export const clock = (booking, minutes) => blockTime(minutes) + (dayOfBlock(minutes) === booking.date ? '' : ` ${shortWeekday(dayOfBlock(minutes))}`);

/** Other bookings that overlap this one once travel and setup are counted. Between two in one visit there is neither. */
export function clashesWith(bookings, booking) {
  const block = timeBlock(booking);
  return bookings.filter(b => {
    if (b.id === booking.id || !isActive(b) || Math.abs(b.date - booking.date) >= 4) return false;
    const other = timeBlock(b);
    return overlaps(other, block) && ((other.start < block.end && block.start < other.end) || !sameVisit(b, booking));
  });
}

/** How long the harpist would wait at a place, or nearby, before the next thing there. Longer if it is further away. */
const STAYS_MINUTES = 120;
const plain = text => text.toLowerCase().replace(/[^\p{L}\p{Nd}]/gu, '');
/** Whether these say the same place, as far as each of them says. Null when neither says one. */
function samePlaceAs(a, b) {
  const both = [[plain(a.venue), plain(b.venue)], [plain(a.address), plain(b.address)]];
  if (!both.flat().some(Boolean)) return null;
  const said = both.filter(([one, other]) => one && other);
  return said.length > 0 && said.every(([one, other]) => one === other);
}
/** Whether one drive does for both, such as two lessons in a row for one family or a day of teaching at a school. */
export function sameVisit(a, b) {
  const [first, second] = sorted([timeBlock(a), timeBlock(b)], block => block.start);
  if (second.start - first.end > Math.max(STAYS_MINUTES, a.travelMinutes + b.travelMinutes)) return false;
  // For one client, both without a place are at the usual one.
  return samePlaceAs(a, b) ?? (a.clientId !== null && a.clientId === b.clientId);
}
/** Puts the bookings that share a drive together, each in the order they start. */
export const visits = bookings => [...groupBy(bookings, b => b.date).values()].flatMap(day => {
  const found = [];
  for (const booking of sorted(day, startOf)) {
    const visit = found.find(v => sameVisit(v.at(-1), booking));
    if (visit) visit.push(booking); else found.push([booking]);
  }
  return found;
});
/** How far it is there and back for all of these, in tenths of a kilometre. */
export const drivenKmTenths = bookings => visits(bookings).reduce((all, visit) => all + Math.max(...visit.map(b => b.returnKmTenths)), 0);
/** The other bookings that a drive to this one was for as well. */
export const sameDrive = (data, booking) => visits(data.bookings.filter(b => b.date === booking.date && (b.status === 'CONFIRMED' || b.status === 'COMPLETED' || b.id === booking.id)))
  .find(v => v.some(b => b.id === booking.id))?.filter(b => b.id !== booking.id) ?? [];
/** Bookings still ahead of us, soonest first. */
export const upcoming = (bookings, today) => sorted(bookings.filter(b => isActive(b) && b.status !== 'COMPLETED' && b.date >= today), startOf);
/** Leaves out bookings whose playing has finished by [minute] of [today]. */
export const notOver = (bookings, today, minute) => bookings.filter(b => timeBlock(b).end > today * DAY + minute);
/** Bookings that start on a day, and any whose travel, setup or late finish runs into it. Cancelled ones come last. */
export const onDay = (bookings, day) => sorted(bookings.filter(b => {
  if (b.date === day) return true;
  if (!isActive(b) || Math.abs(b.date - day) > 3) return false;
  const block = timeBlock(b);
  return block.leave < (day + 1) * DAY && block.home > day * DAY;
}), b => !isActive(b), startOf);

/** Each moment in the day of a booking. [length] is what follows it. */
export function daySteps(booking) {
  const block = timeBlock(booking), lesson = booking.type === 'LESSON', { travelMinutes, setupMinutes } = booking;
  return [
    travelMinutes > 0 && { at: block.leave, label: 'Leave', length: `${asDuration(travelMinutes)} travel` },
    setupMinutes > 0 && { at: block.arrive, label: 'Arrive and set up', length: `${asDuration(setupMinutes)} setup` },
    { at: block.start, label: lesson ? 'Lesson starts' : 'Start playing', length: asDuration(playingMinutes(booking)), playing: true },
    { at: block.end, label: lesson ? 'Lesson ends' : 'Finish', length: travelMinutes > 0 ? `${asDuration(travelMinutes)} travel` : '' },
    travelMinutes > 0 && { at: block.home, label: 'Home', length: '' },
  ].filter(Boolean);
}

/** Moves the start and keeps the length, so the finish moves with it. */
export const withStart = (booking, minute) => ({ ...booking, startMinute: minute, endMinute: mod(booking.endMinute + minute - booking.startMinute, DAY) });

/** Lessons start without travel or setup, because most are taught where the harp already is. */
const usual = (type, settings) => (type === 'LESSON' ? { playing: LESSON_MINUTES, travel: 0, setup: 0 } : { playing: EVENT_MINUTES, travel: settings.defaultTravelMinutes, setup: settings.defaultSetupMinutes });

export function newBooking(settings, date, clientId = null) {
  const { travel, setup } = usual('WEDDING', settings);
  return {
    title: '', type: 'WEDDING', status: 'CONFIRMED', clientId, date, startMinute: 15 * 60, endMinute: 17 * 60, travelMinutes: travel, setupMinutes: setup,
    venue: '', address: '', returnKmTenths: 0, runningOrder: '', dressCode: '', accessNotes: '', notes: '', seriesId: null, studentId: null,
    tripSkipped: 0, noCharge: 0, addedOn: null, otherType: '',
  };
}
/** Changes the type of a new booking. Times that were typed in are kept; untouched ones get the new type's usual values. */
export function withType(booking, type, settings) {
  const before = usual(booking.type, settings), after = usual(type, settings);
  return {
    ...booking, type,
    endMinute: playingMinutes(booking) === before.playing ? (booking.startMinute + after.playing) % DAY : booking.endMinute,
    travelMinutes: booking.travelMinutes === before.travel ? after.travel : booking.travelMinutes,
    setupMinutes: booking.setupMinutes === before.setup ? after.setup : booking.setupMinutes,
  };
}

/** The latest booking at each venue whose name contains what is typed, newest first. */
export function pastVenues(bookings, typed) {
  const wanted = typed.trim().toLowerCase();
  if (wanted.length < 2) return [];
  return distinctBy(sorted(bookings.filter(b => b.venue.toLowerCase().includes(wanted)), b => -b.date), b => b.venue.trim().toLowerCase()).slice(0, 3);
}
/** Copies what stays the same about a venue. Notes already typed are kept. */
export const atVenueOf = (booking, past) => ({
  ...booking, venue: past.venue.trim(), address: past.address, travelMinutes: past.travelMinutes, returnKmTenths: past.returnKmTenths,
  accessNotes: booking.accessNotes.trim() ? booking.accessNotes : past.accessNotes,
});

// Time off

export const timeOffName = off => off.title.trim() || 'Time off';
/** "3 January 2027", or "20 December 2026 to 1 February 2027". */
export const daysOf = off => (off.firstDay === off.lastDay ? asLongDate(off.firstDay) : `${asLongDate(off.firstDay)} to ${asLongDate(off.lastDay)}`);
export const offOn = (timeOff, day) => timeOff.find(off => day >= off.firstDay && day <= off.lastDay) ?? null;
/** What is on now or still to come, soonest first. */
export const aheadOff = (timeOff, today) => sorted(timeOff.filter(off => off.lastDay >= today), off => off.firstDay);
const within = (booking, off) => booking.date >= off.firstDay && booking.date <= off.lastDay;
/** What the harpist agreed to do in this time off, and may want to move or cancel. */
export const bookingsIn = (data, off, today, minute) => notOver(data.bookings, today, minute).filter(b => within(b, off) && (b.status === 'CONFIRMED' || b.status === 'ENQUIRY'));
/** Lessons in this time off that were cancelled, but whose clients haven't been told, so they can still go ahead after all. */
export function canPutBack(data, off, today, minute) {
  const untold = new Set(data.untoldChanges.map(c => c.bookingId));
  return notOver(data.bookings, today, minute).filter(b => b.type === 'LESSON' && within(b, off) && b.status === 'CANCELLED' && untold.has(b.id));
}

// Runs of bookings

/** The bookings added together with this one, in date order, or only this one if it was added alone. */
export const runOf = (bookings, booking) => (booking.seriesId === null ? [booking] : sorted(bookings.filter(b => b.seriesId === booking.seriesId), b => b.date, b => b.startMinute));
/** Finished ones are left alone, because they are a record of what happened. */
export const laterInRun = (bookings, booking) => runOf(bookings, booking).filter(b => b.id !== booking.id && b.date > booking.date && b.status !== 'COMPLETED');

/** Makes the change from [before] to [after] on another booking in the run. Anything already different on it was changed on its own, so it stays. */
export function withSameChange(booking, before, after) {
  const changed = { ...booking };
  const together = columns => { if (columns.every(c => booking[c] === before[c])) for (const c of columns) changed[c] = after[c]; };
  together(['startMinute', 'endMinute']);
  together(['type', 'otherType']);
  if (after.status !== 'COMPLETED') together(['status']);
  for (const column of ['title', 'clientId', 'studentId', 'travelMinutes', 'setupMinutes', 'venue', 'address', 'returnKmTenths', 'runningOrder', 'dressCode', 'accessNotes', 'notes']) together([column]);
  if (mod(booking.date - before.date, 7) === 0) changed.date = booking.date + after.date - before.date;
  return changed;
}
const differ = (a, b) => Object.keys(a).some(column => a[column] !== b[column]);
/** What changing the rest of the run as well would do: how many bookings change, and how many of those would then overlap something. */
export function runChange(bookings, before, after) {
  const changed = laterInRun(bookings, before).map(old => [old, withSameChange(old, before, after)]).filter(([old, now]) => differ(old, now));
  const ids = new Set([...changed.map(([old]) => old.id), before.id]), others = bookings.filter(b => !ids.has(b.id));
  return { count: changed.length, newClashes: changed.filter(([old, now]) => isActive(now) && clashesWith(others, now).length && !clashesWith(others, old).length).length };
}

/**
 * Everything on the booking form. A new client or student is saved together with the booking.
 * needsDate is true until someone has said which day it is, so that a guess is never saved.
 */
export const bookingForm = (booking, more = {}) => ({ booking, newClient: null, newStudent: null, everyWeeks: 0, times: 8, needsDate: false, skipTimeOff: true, ...more });
const isRun = form => !form.booking.id && form.everyWeeks > 0;
/** One booking, or a run of them on the same weekday. Any that would fall in time off are left out, and the run goes on for longer instead. */
export function bookingsFrom(form, timeOff) {
  if (!isRun(form)) return [form.booking];
  const found = [];
  for (let day = form.booking.date; found.length < form.times && found.length < 400 && day < form.booking.date + 20_000; day += 7 * form.everyWeeks) {
    if (!form.skipTimeOff || !offOn(timeOff, day)) found.push({ ...form.booking, date: day });
  }
  return found;
}
/** The days of the run that fall in time off, whether they are skipped or not. */
export function daysOff(form, timeOff) {
  if (!isRun(form)) return [];
  const last = bookingsFrom(form, timeOff).at(-1)?.date ?? form.booking.date, days = [];
  for (let day = form.booking.date; day <= last; day += 7 * form.everyWeeks) if (offOn(timeOff, day)) days.push(day);
  return days;
}
/** What has to be fixed before saving, or blank. */
export function bookingProblem({ booking, newClient, newStudent, needsDate }) {
  if (newClient && !newClient.name.trim()) return 'Add the new client’s name, or choose no client.';
  if (booking.type === 'LESSON' && newStudent !== null && !newStudent.trim()) return 'Add the student’s name, or choose no student.';
  if (needsDate) return 'Choose the date.';
  if (booking.startMinute === booking.endMinute) return 'The start and finish times are the same.';
  return '';
}
/** Another client means another student: theirs, when they have only one. */
export function withBookingClient(form, id, students) {
  const theirs = students.filter(s => s.clientId === id);
  return { ...form, booking: { ...form.booking, clientId: id, studentId: theirs.length === 1 ? theirs[0].id : null }, newClient: null, newStudent: null };
}
/** A form for the same thing again: more of the run, starting where it leaves off, or one more booking on another day. */
export function again(bookings, booking, today) {
  const run = runOf(bookings, booking), { id, ...rest } = booking, fresh = { ...rest, status: 'CONFIRMED', tripSkipped: 0, noCharge: 0 };
  if (run.length < 2) return bookingForm({ ...fresh, date: Math.max(today, booking.date + 7), seriesId: null }, { needsDate: true });
  const gap = Math.trunc((run.at(-1).date - run.at(-2).date) / 7), weeks = [1, 2, 4].includes(gap) ? gap : 1;
  // The day of the week this one is on, in case the last one was moved.
  const next = run.at(-1).date + 7 * weeks, off = mod(booking.date - next, 7);
  return bookingForm({ ...fresh, date: next + (off > 3 ? off - 7 : off) }, { everyWeeks: weeks, times: Math.min(52, Math.max(2, run.length)) });
}

/** What to store for a booking, without stray spaces. */
export function trimmedBooking(booking) {
  const kept = { ...booking, otherType: ownWords(booking.type === 'OTHER', booking.otherType) };
  for (const column of ['title', 'venue', 'address', 'runningOrder', 'dressCode', 'accessNotes', 'notes']) kept[column] = kept[column].trim();
  return kept;
}

// Bookings that have moved or been called off since their client last heard about them. Harpy keeps
// what the client was told, writes the message, and waits for the harpist to say that they know.

/** Whether a client who was told one thing would want to hear about the other. Filling in a venue that was missing isn't news. */
const isNews = (before, after) => before.date !== after.date || before.startMinute !== after.startMinute ||
  (before.venue.trim() !== '' && after.venue.trim() !== '' && before.venue.trim() !== after.venue.trim());
/** What to remember when a booking changes, or null when the client doesn't need to hear about it. */
export function toRemember(before, after, today) {
  const news = before.status === 'CONFIRMED' && before.clientId !== null && before.clientId === after.clientId && before.date >= today &&
    (after.status === 'CANCELLED' || (after.status === 'CONFIRMED' && isNews(before, after)));
  return news ? { bookingId: before.id, date: before.date, startMinute: before.startMinute, venue: before.venue } : null;
}

const cancelled = change => change.booking.status === 'CANCELLED';
/** Clients who don't know about a change yet, each with one message for all of them. Once the day has gone there is nothing left to tell. */
export function toTell(data, today) {
  const changes = data.untoldChanges.map(told => ({ booking: data.booking(told.bookingId), told })).filter(({ booking, told }) => {
    if (!booking || !data.client(booking.clientId)) return false;
    if (booking.status === 'CANCELLED') return told.date >= today;
    return booking.status === 'CONFIRMED' && Math.max(told.date, booking.date) >= today && isNews(told, booking);
  });
  const all = [...groupBy(changes, c => c.booking.clientId)].map(([clientId, theirs]) => {
    const client = data.client(clientId), list = sorted(theirs, c => c.told.date, c => c.told.startMinute);
    return { client, changes: list, subject: subjectFor(list), message: `${greeting(client)}\n\n${wordsFor(data, list)}\n\n${signOff(data)}` };
  });
  return sorted(all, item => item.changes[0].told.date);
}
/** For the list of clients to write to. A funeral is only offered on the booking itself. */
export const toTellAbout = (data, today) => toTell(data, today).filter(item => item.changes.some(c => c.booking.type !== 'FUNERAL'));
export const tellTitle = item => `Let ${item.client.name.trim() || 'your client'} know`;

const firstWord = text => text.trim().split(' ')[0];
/** "Isla", or null when the lesson is for the client, or nobody has said who it is for. */
function studentIn(data, booking) {
  const student = firstWord(data.student(booking.studentId)?.name ?? '');
  return student && student !== firstWord(data.client(booking.clientId)?.name ?? '') ? student : null;
}
/** "Isla's harp lesson" or "my booking for your wedding". */
export function what(data, booking) {
  if (booking.type !== 'LESSON') return `my booking for ${yourEvent(booking, whose(data, booking, booking.clientId))}`;
  const student = studentIn(data, booking);
  return `${student ? `${student}'s` : 'your'} harp lesson`;
}
const whenText = (at, place) => `${weekday(at.date)} ${asLongDate(at.date)}, ${asTime(at.startMinute)}${place && at.venue.trim() ? `, at ${at.venue.trim()}` : ''}`;
const areLessons = changes => changes.every(c => c.booking.type === 'LESSON');

/** When each student whose lesson was cancelled comes next, so that nobody has to ask when lessons start again. */
function nextLessons(data, changes) {
  if (!areLessons(changes)) return '';
  const students = groupBy(changes, c => c.booking.studentId);
  return [...students.values()].map(([first]) => {
    const theirs = data.bookings.filter(b => b.type === 'LESSON' && b.status === 'CONFIRMED' && b.clientId === first.booking.clientId && b.studentId === first.booking.studentId && b.date > first.told.date);
    const next = sorted(theirs, b => b.date, b => b.startMinute)[0];
    if (!next) return null;
    const student = studentIn(data, first.booking);
    return `${students.size > 1 ? (student ? `${student}'s next one` : 'Your next one') : 'The next one'} is ${whenText(next, false)}.`;
  }).filter(Boolean).join('\n');
}
function subjectFor(changes) {
  const thing = areLessons(changes) ? 'harp lesson' : 'harp booking', [one] = changes;
  if (changes.length > 1) return changes.every(cancelled) ? `Cancelled ${thing}s` : `Changes to your ${thing}s`;
  return cancelled(one) ? `Your ${thing} on ${asLongDate(one.told.date)} is cancelled` : `Change to your ${thing} on ${asLongDate(one.told.date)}`;
}
function wordsFor(data, changes) {
  const lessons = areLessons(changes), allOff = changes.every(cancelled), [one] = changes;
  // Brothers and sisters often share a client, so each line says whose lesson it is.
  const whose = new Set(changes.map(c => c.booking.studentId)).size > 1;
  // The place is only worth saying when it is what changed.
  const moved = c => c.told.venue.trim() !== c.booking.venue.trim();
  const now = c => whenText(c.booking, moved(c));
  const before = c => { const student = whose && studentIn(data, c.booking); return (student ? `${student}, ` : '') + whenText(c.told, !cancelled(c) && moved(c)); };
  let body;
  if (changes.length > 1 && allOff) body = `This is to confirm that these ${lessons ? 'harp lessons' : 'bookings'} are cancelled:\n\n${changes.map(before).join('\n')}`;
  else if (changes.length > 1) body = `Here are some changes to ${lessons ? 'the harp lessons' : 'our bookings'}:\n\n${changes.map(c => `${before(c)}\n${cancelled(c) ? 'This one is cancelled.' : `Now ${now(c)}`}`).join('\n\n')}`;
  else if (cancelled(one)) body = `This is to confirm that ${what(data, one.booking)} on ${before(one)} is cancelled.`;
  else body = `This is to confirm the change to ${what(data, one.booking)}.\n\nBefore: ${before(one)}\nNow: ${now(one)}`;
  return filled([body, allOff ? nextLessons(data, changes) : '', allOff ? 'Please let me know if you have any questions.' : "Please let me know if that doesn't suit you."]).join('\n\n');
}
/** "You cancelled Tuesday 3 February 2027, 4:00 pm." for the harpist. */
export function tellSummary({ changes }) {
  const [one] = changes, off = changes.filter(cancelled).length, moved = changes.length - off;
  if (changes.length > 1) {
    const how = moved === 0 ? ' cancelled' : off === 0 ? ' changed' : `, ${moved} changed and ${off} cancelled`;
    return `${bookingCount(changes.map(c => c.booking))}${how}. One message covers them all.`;
  }
  if (cancelled(one)) return `You cancelled ${whenText(one.told, false)}.`;
  return `It was ${whenText(one.told, one.told.date === one.booking.date && one.told.startMinute === one.booking.startMinute)}.`;
}

export const lessonCount = n => (n === 1 ? '1 lesson' : `${n} lessons`);
/** "4 lessons", or "3 bookings" when they aren't all lessons. */
export const bookingCount = bookings => (bookings.every(b => b.type === 'LESSON') ? lessonCount(bookings.length) : bookings.length === 1 ? '1 booking' : `${bookings.length} bookings`);

/** "Leave tomorrow at 1:30 pm", or "Starts ..." when no travel or setup time is set. */
export function departure(booking, today) {
  const block = timeBlock(booking), day = dayOfBlock(block.leave), near = { 0: 'today', 1: 'tomorrow', '-1': 'yesterday' };
  return `${block.leave === block.start ? 'Starts' : 'Leave'} ${near[day - today] ?? asShortDate(day, today)} at ${blockTime(block.leave)}`;
}

/** "21 to 27 Dec" or "28 Dec to 3 Jan", with the year when none of the week is in the current one. */
export function weekName(first, today) {
  const from = dateOf(first), to = dateOf(first + 6), year = dateOf(today).year;
  return `${from.month === to.month ? from.day : `${from.day} ${shortMonth(from.month)}`} to ${to.day} ${shortMonth(to.month)}${from.year === year || to.year === year ? '' : ` ${to.year}`}`;
}
/**
 * Everything on one day of the week view, in minutes from that day's midnight. Something that
 * finishes after midnight stays on the day it began. Things on at the same time each get a lane.
 */
export function stripsOn(bookings, day) {
  const strips = bookings.filter(b => isActive(b) && b.date === day).map(booking => {
    const { leave, home, start, end } = timeBlock(booking), midnight = day * DAY;
    return { from: leave - midnight, to: home - midnight, start: start - midnight, end: end - midnight, booking, lane: 0, lanes: 1 };
  }).sort(by(s => s.from, s => -s.to));
  let group = [], ends = [];
  const finish = () => { for (const strip of group) strip.lanes = ends.length; group = []; ends = []; };
  for (const strip of strips) {
    if (ends.length && ends.every(end => end <= strip.from)) finish();
    const free = ends.findIndex(end => end <= strip.from);
    strip.lane = free >= 0 ? free : ends.length;
    ends[strip.lane] = strip.to;
    group.push(strip);
  }
  finish();
  return strips;
}
/** The hours a week has to show: 8 am to 8 pm, stretched for anything earlier or later. */
export const hoursShown = strips => [Math.min(8, ...strips.map(s => Math.floor(s.from / 60))), Math.max(20, ...strips.map(s => Math.ceil(s.to / 60)))];


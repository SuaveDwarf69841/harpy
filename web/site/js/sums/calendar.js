/*
 * What goes on which day of the calendar, and where on it. The same as feature/bookings/CalendarPlan.kt
 * on the phone, without the events that the phone shows from its other calendars.
 */
import { contactOf } from '../data.js';
import { DAY, asTime, by, dateOf, dayOf, monthName, shortMonth, sorted } from '../formats.js';
import { typeName } from '../words.js';
import { clashesWith, isActive, timeBlock } from './planning.js';

/** The first day of the month this day is in, or of one that is [on] months later. */
export const monthStart = (day, on = 0) => { const { year, month } = dateOf(day), months = year * 12 + month - 1 + on; return dayOf(Math.floor(months / 12), (months % 12) + 1, 1); };
export const monthEnd = day => monthStart(day, 1) - 1;

/** "December", "Dec to Jan" for days in both, and the year when none of them are in this one. */
export function spanName(first, last, today) {
  const from = dateOf(first), to = dateOf(last), { year } = dateOf(today);
  return (monthStart(first) === monthStart(last) ? monthName(from.month) : `${shortMonth(from.month)} to ${shortMonth(to.month)}`) + (from.year === year || to.year === year ? '' : ` ${to.year}`);
}

/**
 * Bookings that aren't cancelled as they fall on one day, with their travel and setup, in minutes from that
 * day's midnight. What runs past midnight carries on at the top of the next day. Things on at the same time
 * share the width in lanes, and things that don't touch each other each get the whole of it.
 */
export function stripsOn(bookings, day) {
  const midnight = day * DAY, minute = at => Math.min(DAY, Math.max(0, at - midnight));
  const strips = near(bookings, day).filter(isActive).map(booking => ({ booking, ...timeBlock(booking) })).filter(b => b.leave < midnight + DAY && b.home > midnight)
    .map(({ booking, leave, home }) => ({ booking, from: minute(leave), to: minute(home), lane: 0, lanes: 1 })).sort(by(s => s.from, s => -s.to));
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
/** The longest a booking can reach into other days, with a day's playing and a day's travel and setup either side. */
const near = (bookings, day) => bookings.filter(b => Math.abs(b.date - day) < 4);

/** The times on [day] when a booking runs into another, in minutes from midnight. */
export function clashTimes(bookings, day) {
  const midnight = day * DAY, times = new Map();
  for (const booking of near(bookings, day).filter(isActive)) {
    const block = timeBlock(booking);
    for (const other of clashesWith(bookings, booking).map(timeBlock)) {
      const from = Math.max(other.leave, block.leave, midnight), to = Math.min(other.home, block.home, midnight + DAY);
      if (from < to) times.set(`${from} ${to}`, { from: from - midnight, to: to - midnight });
    }
  }
  return [...times.values()];
}
/** The pairs of bookings that overlap on a day, each said once. The first of each pair starts that day. */
export function clashingPairs(bookings, day) {
  const said = new Set();
  return sorted(bookings.filter(b => b.date === day && isActive(b)), b => timeBlock(b).start).flatMap(booking => clashesWith(bookings, booking).map(other => [booking, other]))
    .filter(pair => { const key = pair.map(b => b.id).sort().join(' '); return !said.has(key) && said.add(key); });
}

/**
 * The hour to put at the top when [visible] hours fit on the screen. The day starts at 8 am unless
 * something is on earlier, and moves on to show an evening, as long as nothing before it is lost.
 */
export function firstHour(strips, visible) {
  // What carries on from the night before is not where the day begins.
  const starts = strips.filter(s => s.from > 0).map(s => s.from / 60);
  if (!starts.length) return 8;
  const from = Math.min(...starts), to = Math.max(...strips.map(s => s.to / 60)), morning = Math.min(8, from);
  return to <= morning + visible ? morning : Math.max(morning, Math.min(from, to - visible));
}

/** Time off over [days] days starting with [first], from one of them to another, counted from 0. No two in a lane share a day. */
export function barsIn(first, days, timeOff) {
  const last = first + days - 1, lanes = [];
  return timeOff.filter(off => off.firstDay <= last && off.lastDay >= first)
    .map(off => ({ off, from: Math.max(off.firstDay, first) - first, to: Math.min(off.lastDay, last) - first, startsBefore: off.firstDay < first, endsAfter: off.lastDay > last }))
    .sort(by(b => b.from, b => b.from - b.to))
    .map(bar => {
      const free = lanes.findIndex(end => end < bar.from), lane = free >= 0 ? free : lanes.length;
      lanes[lane] = bar.to;
      return { ...bar, lane };
    });
}
/**
 * What fits in a day of the month, line by line from the top, and how many [more] there are. A line is a bar
 * passing through, a booking that starts then, or null. [bars] are those of the week, and [column] is where the day comes in it.
 */
export function monthDay(day, column, bars, bookings, room) {
  const through = bars.filter(b => column >= b.from && column <= b.to), lines = Array(Math.max(-1, ...through.map(b => b.lane)) + 1).fill(null);
  for (const bar of through) lines[bar.lane] = { bar };
  // Bookings go in the gaps first.
  for (const booking of sorted(bookings.filter(b => b.date === day && isActive(b)), b => timeBlock(b).start)) {
    const gap = lines.indexOf(null);
    if (gap >= 0) lines[gap] = { booking }; else lines.push({ booking });
  }
  if (lines.length <= room) return { lines, more: 0 };
  const shown = Math.max(0, room - 1);
  return { lines: lines.slice(0, shown), more: lines.slice(shown).filter(Boolean).length };
}

/**
 * Every day with something on it, and today whether or not there is, as {day, off, bookings}. Time off is
 * listed on the day it starts, and again today when it is still on. Cancelled bookings come last.
 */
export function scheduleOf(bookings, timeOff, today) {
  const days = new Map(), on = day => { if (!days.has(day)) days.set(day, { day, off: [], bookings: [] }); return days.get(day); };
  on(today);
  for (const off of timeOff) for (const day of new Set([off.firstDay, today >= off.firstDay && today <= off.lastDay ? today : off.firstDay])) on(day).off.push(off);
  for (const booking of sorted(bookings, b => !isActive(b), b => timeBlock(b).start)) on(booking.date).bookings.push(booking);
  return sorted([...days.values()], d => d.day);
}

/** "3 pm", or "3:15 pm" when it isn't on the hour. */
export const briefTime = at => asTime(at).replace(':00', '');
/** "3 to 5 pm" or "11:30 am to 1 pm", for where there is little room. */
export function briefTimes(from, to) {
  const half = at => Math.floor((((at % DAY) + DAY) % DAY) / (12 * 60));
  return half(from) === half(to) && to - from < 12 * 60 ? `${briefTime(from).split(' ')[0]} to ${briefTime(to)}` : `${briefTime(from)} to ${briefTime(to)}`;
}
/** Who or what it is, without the kind of booking, for where one or two words are all that fits. */
export const briefTitle = (data, b) => b.title.trim() || data.student(b.studentId)?.name.trim() || data.client(contactOf(b))?.name.trim() || typeName(b);

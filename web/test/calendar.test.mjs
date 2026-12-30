import test from 'node:test';
import assert from 'node:assert/strict';
import { dayOf, monday } from '../site/js/formats.js';
import { barsIn, briefTimes, clashTimes, clashingPairs, firstHour, monthDay, monthEnd, monthStart, scheduleOf, spanName, stripsOn } from '../site/js/sums/calendar.js';

/* What goes where on the calendar. The same cases as CalendarPlanTest.kt on the phone. */

const saturday = dayOf(2027, 3, 6);
const wedding = (id, startMinute, endMinute, travelMinutes = 0, date = saturday, more = {}) => ({ id, title: '', type: 'WEDDING', status: 'CONFIRMED', clientId: null, studentId: null, venue: '', address: '', date, startMinute, endMinute, travelMinutes, setupMinutes: 0, ...more });

test('names the month, both months, or the year when it is another', () => {
  const today = dayOf(2026, 12, 24), week = (...day) => { const first = monday(dayOf(...day)); return spanName(first, first + 6, today); };
  assert.equal(week(2026, 12, 9), 'December');
  assert.equal(week(2026, 12, 30), 'Dec to Jan');
  assert.equal(week(2027, 1, 13), 'January 2027');
  assert.equal(week(2027, 4, 1), 'Mar to Apr 2027');
});
test('months start and end where they should', () => {
  assert.deepEqual([monthStart(dayOf(2026, 12, 24)), monthStart(dayOf(2026, 12, 24), 1), monthStart(dayOf(2027, 1, 31), -1), monthStart(dayOf(2027, 1, 31), -13)], [dayOf(2026, 12, 1), dayOf(2027, 1, 1), dayOf(2026, 12, 1), dayOf(2025, 12, 1)]);
  assert.equal(monthEnd(dayOf(2028, 2, 3)), dayOf(2028, 2, 29));
});
test('short times leave out what is plain', () => {
  const times = (from, to) => briefTimes(saturday * 1440 + from, saturday * 1440 + to);
  assert.equal(times(900, 1020), '3 to 5 pm');
  assert.equal(times(690, 780), '11:30 am to 1 pm');
  assert.equal(times(1260, 1500), '9 pm to 1 am');
  assert.equal(times(720, 1440), '12 pm to 12 am');
});
test('a late finish carries on the next day', () => {
  const late = wedding('a', 21 * 60, 60, 30);
  assert.deepEqual(stripsOn([late], saturday).map(s => [s.from, s.to]), [[20 * 60 + 30, 1440]]);
  assert.deepEqual(stripsOn([late], saturday + 1).map(s => [s.from, s.to]), [[0, 90]]);
  assert.deepEqual(stripsOn([late], saturday + 2), []);
  assert.deepEqual(stripsOn([{ ...late, status: 'CANCELLED' }], saturday), []);
});
test('things at the same time share the width', () => {
  const strips = stripsOn([wedding('a', 600, 720), wedding('b', 660, 780), wedding('c', 720, 800), wedding('d', 900, 960)], saturday);
  assert.deepEqual(strips.map(s => [s.booking.id, s.lane, s.lanes]), [['a', 0, 2], ['b', 1, 2], ['c', 0, 2], ['d', 0, 1]]);
});
test('overlaps count travel, and are each said once', () => {
  const all = [wedding('a', 600, 720, 30, saturday, { venue: 'Here' }), wedding('b', 740, 800, 30, saturday, { venue: 'There' }), wedding('c', 1000, 1060)];
  assert.deepEqual(clashTimes(all, saturday), [{ from: 710, to: 750 }]);
  assert.deepEqual(clashingPairs(all, saturday).map(pair => pair.map(b => b.id)), [['a', 'b']]);
  assert.deepEqual(clashTimes(all, saturday + 1), []);
});
test('the hours open where the work is', () => {
  const open = (bookings, visible = 10) => firstHour(stripsOn(bookings, saturday), visible);
  assert.equal(open([]), 8);
  assert.equal(open([wedding('a', 600, 700)]), 8);
  assert.equal(open([wedding('a', 390, 700)]), 6.5);
  assert.equal(open([wedding('a', 1140, 1380)]), 13);
  assert.equal(open([wedding('a', 600, 700), wedding('b', 1140, 1380)]), 10);
  assert.equal(open([wedding('a', 1260, 60, 0, saturday - 1)]), 8);
});
test('time off runs across the week', () => {
  const first = monday(saturday), off = (id, from, to) => ({ id, title: '', firstDay: first + from, lastDay: first + to });
  const bars = barsIn(first, 7, [off('a', -3, 2), off('b', 1, 4), off('c', 3, 9), off('d', 8, 9)]);
  assert.deepEqual(bars.map(b => [b.off.id, b.from, b.to, b.lane, b.startsBefore, b.endsAfter]), [['a', 0, 2, 0, true, false], ['b', 1, 4, 1, false, false], ['c', 3, 6, 0, false, true]]);
});
test('a day of the month says what doesn’t fit', () => {
  const first = monday(saturday), bars = barsIn(first, 7, [{ id: 'o', firstDay: saturday, lastDay: saturday }]), all = [900, 600, 700, 800].map((at, i) => wedding(`b${i}`, at, at + 30));
  const ids = day => day.lines.map(l => l?.booking?.id ?? l?.bar.off.id);
  assert.deepEqual([ids(monthDay(saturday, 5, bars, all, 5)), monthDay(saturday, 5, bars, all, 5).more], [['o', 'b1', 'b2', 'b3', 'b0'], 0]);
  assert.deepEqual([ids(monthDay(saturday, 5, bars, all, 3)), monthDay(saturday, 5, bars, all, 3).more], [['o', 'b1'], 3]);
  assert.deepEqual(monthDay(saturday, 5, bars, all, 1), { lines: [], more: 5 });
});
test('the schedule has every day with something on it, and today', () => {
  const today = saturday - 1, off = { id: 'o', firstDay: today - 2, lastDay: today + 3 };
  const days = scheduleOf([wedding('a', 900, 960), wedding('b', 600, 660, 0, saturday, { status: 'CANCELLED' }), wedding('c', 600, 660, 0, today - 30)], [off], today);
  assert.deepEqual(days.map(d => [d.day - today, d.off.length, d.bookings.map(b => b.id).join('')]), [[-30, 0, 'c'], [-2, 1, ''], [0, 1, ''], [1, 0, 'ab']]);
});

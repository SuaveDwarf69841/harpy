/*
 * Dates, money and times as people read them. The same as domain/Formats.kt and FinancialYear.kt on
 * the phone. A day is a number of days since 1 January 1970, money is in cents, distance is in tenths
 * of a kilometre, and a time is in minutes after midnight.
 */

const DAY_MS = 86_400_000;
export const DAY = 24 * 60;

export const MONTHS = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];
const WEEKDAYS = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];

/** Months run from 1, and one past the end of the year carries on into the next. */
export const dayOf = (year, month, day) => Math.floor(Date.UTC(year, month - 1, day) / DAY_MS);
/** weekday is 1 for Monday to 7 for Sunday. */
export function dateOf(day) {
  const d = new Date(day * DAY_MS);
  return { year: d.getUTCFullYear(), month: d.getUTCMonth() + 1, day: d.getUTCDate(), weekday: ((d.getUTCDay() + 6) % 7) + 1 };
}
export const todayNow = () => { const d = new Date(); return dayOf(d.getFullYear(), d.getMonth() + 1, d.getDate()); };
export const minuteNow = () => { const d = new Date(); return d.getHours() * 60 + d.getMinutes(); };

const monthLength = (year, month) => new Date(Date.UTC(year, month, 0)).getUTCDate();
/** The same day of a later month, or its last day if it is shorter. */
export function plusMonths(day, months) {
  const { year, month, day: d } = dateOf(day), first = dateOf(dayOf(year, month + months, 1));
  return dayOf(first.year, first.month, Math.min(d, monthLength(first.year, first.month)));
}
export const plusYears = (day, years) => plusMonths(day, years * 12);
/** Whole months from one day to a later one. */
export function monthsBetween(from, to) {
  const a = dateOf(from), b = dateOf(to);
  return (b.year - a.year) * 12 + b.month - a.month - (b.day < a.day ? 1 : 0);
}

export const mod = (n, by) => ((n % by) + by) % by;
const thousands = n => String(n).replace(/\B(?=(\d{3})+$)/g, ',');
const two = n => String(n).padStart(2, '0');

/** 123450 becomes "$1,234.50". */
export const asMoney = cents => `${cents < 0 ? '-' : ''}$${thousands(Math.floor(Math.abs(cents) / 100))}.${two(Math.abs(cents) % 100)}`;

/** Reads a number exactly, moved [places] to the right and rounded half away from zero. Null if it isn't one. */
function parseNumber(text, places) {
  const found = /^([+-]?)(\d*)\.?(\d*)$/.exec(text.trim());
  if (!found || !(found[2] + found[3])) return null;
  const digits = found[3].padEnd(places + 1, '0');
  const value = Number(found[2] + digits.slice(0, places)) + (digits[places] >= '5' ? 1 : 0);
  return found[1] === '-' ? -value || 0 : value;
}
/** Reads what a person types, such as "1,234.5" or "$80". Null if it is not an amount. */
export function parseCents(text) {
  const cents = parseNumber(text.replace(/[$,]/g, ''), 2);
  return cents === null || Math.abs(cents) > 1_000_000_000 ? null : cents;
}
export function parseTenths(text) {
  const tenths = parseNumber(text.replace(/,/g, ''), 1);
  return tenths === null || tenths < 0 || tenths > 1_000_000 ? null : tenths;
}
export const tenthsText = tenths => thousands(Math.floor(tenths / 10)) + (tenths % 10 ? `.${tenths % 10}` : '');
/** 1234 becomes "123.4 km". */
export const asKm = tenths => `${tenthsText(tenths)} km`;

/** Minutes after midnight become "3:05 pm". Wraps, so 24:30 reads "12:30 am". */
export function asTime(minutes) {
  const minute = mod(minutes, DAY), hour = Math.floor(minute / 60);
  return `${hour % 12 || 12}:${two(minute % 60)} ${hour < 12 ? 'am' : 'pm'}`;
}
/** "1 hr 30 min". */
export const asDuration = minutes => {
  const hours = Math.floor(minutes / 60), rest = minutes % 60;
  return [hours > 0 && `${hours} hr`, (rest > 0 || minutes === 0) && `${rest} min`].filter(Boolean).join(' ');
};

const sameYear = (day, today) => dateOf(day).year === dateOf(today).year;
export const monthName = month => MONTHS[month - 1];
export const shortMonth = month => MONTHS[month - 1].slice(0, 3);
export const weekday = day => WEEKDAYS[dateOf(day).weekday - 1];
export const shortWeekday = day => weekday(day).slice(0, 3);
/** "Sat 3 Jan", with the year when it is not the current one. */
export function asShortDate(day, today) {
  const { year, month, day: d } = dateOf(day);
  return `${shortWeekday(day)} ${d} ${shortMonth(month)}${sameYear(day, today) ? '' : ` ${year}`}`;
}
/** "3 January 2027", for documents. */
export const asLongDate = day => { const { year, month, day: d } = dateOf(day); return `${d} ${monthName(month)} ${year}`; };
const near = { 0: 'Today', 1: 'Tomorrow', '-1': 'Yesterday' };
/** "Today", "Tomorrow", or the short date. */
export const asRelativeDate = (day, today) => near[day - today] ?? asShortDate(day, today);
/** "today", "tomorrow", or the short date, for the middle of a sentence. */
export const inSentence = (day, today) => near[day - today]?.toLowerCase() ?? asShortDate(day, today);
/** "Tomorrow, Friday 25 December", with the year when it is not the current one. */
export function asFullDate(day, today) {
  const { year, month, day: d } = dateOf(day), soon = near[day - today];
  return `${soon ? `${soon}, ` : ''}${weekday(day)} ${d} ${monthName(month)}${sameYear(day, today) ? '' : ` ${year}`}`;
}
/** "December 2026" */
export const monthLabel = day => { const { year, month } = dateOf(day); return `${monthName(month)} ${year}`; };
/** The Monday of the week this day is in. */
export const monday = day => day - (dateOf(day).weekday - 1);

/** Australian financial year, by the year it ends in: 2027 is 1 July 2026 to 30 June 2027. */
export const yearOf = day => { const { year, month } = dateOf(day); return month >= 7 ? year + 1 : year; };
export const yearStart = year => dayOf(year - 1, 7, 1);
export const yearEnd = year => dayOf(year, 6, 30);
export const inYear = (day, year) => day !== null && day >= yearStart(year) && day <= yearEnd(year);
/** "2026-27" */
export const yearLabel = year => `${year - 1}-${two(year % 100)}`;

export const lower = text => text.charAt(0).toLowerCase() + text.slice(1);
export const upper = text => text.charAt(0).toUpperCase() + text.slice(1);
/** "business name, ABN and bank details" */
export const asSentence = list => (list.length < 2 ? list.join('') : `${list.slice(0, -1).join(', ')} and ${list.at(-1)}`);
export const filled = list => list.map(s => (s || '').trim()).filter(Boolean);
export const count = (n, one, many) => `${n} ${n === 1 ? one : many}`;

/** Sums and orders used all over the place. */
export const sum = (list, of = x => x) => list.reduce((total, item) => total + of(item), 0);
/** Compares by each of these in turn. False comes before true. */
export const by = (...keys) => (a, b) => {
  for (const key of keys) {
    const x = key(a), y = key(b);
    if (x !== y) return x < y ? -1 : 1;
  }
  return 0;
};
export const sorted = (list, ...keys) => [...list].sort(by(...keys));
export function groupBy(list, key) {
  const groups = new Map();
  for (const item of list) { const k = key(item); if (groups.has(k)) groups.get(k).push(item); else groups.set(k, [item]); }
  return groups;
}
export function distinctBy(list, key) {
  const seen = new Set();
  return list.filter(item => { const k = key(item); return !seen.has(k) && seen.add(k); });
}
export const distinct = list => [...new Set(list)];
export const least = (list, key) => list.reduce((best, item) => (best === null || key(item) < key(best) ? item : best), null);
/** The first of the largest. */
export const most = (list, key) => list.reduce((best, item) => (best === null || key(item) > key(best) ? item : best), null);
/** GST inside a GST-inclusive amount: one eleventh, to the nearest cent. */
export const gstIn = cents => Math.floor((cents * 2 + 11) / 22);
/** To the nearest cent. */
export const percentOf = (cents, percent) => Math.floor((cents * percent * 2 + 100) / 200);
/** Estimates don't deserve cents. */
export const asWholeDollars = cents => asMoney(Math.floor((cents + 50) / 100) * 100).replace(/\.00$/, '');

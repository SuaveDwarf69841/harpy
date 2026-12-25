/*
 * Harp strings, when harp work is due, and what the log says. The same as feature/harps/HarpCare.kt
 * and HarpString.kt. A string is its place, counting down from the highest string of a concert harp,
 * so 0 is the G above the first octave and 46 is seventh octave C.
 */
import { distinct, distinctBy, filled, inSentence, least, lower, monthsBetween, plusMonths, plusYears, sorted } from '../formats.js';
import { CARE_KINDS } from '../words.js';

export const LOWEST_STRING = 46;
export const letterOf = place => 'GFEDCBA'[place % 7];
export const octaveOf = place => Math.floor((place + 5) / 7);
/** "3C", which is also how it is stored. */
export const codeOf = place => `${octaveOf(place)}${letterOf(place)}`;
export const octaveLabel = octave => ['Top', '1st', '2nd', '3rd'][octave] ?? `${octave}th`;
/** "3rd octave C" */
export const stringLabel = place => `${octaveLabel(octaveOf(place))} octave ${letterOf(place)}`;
export function stringOf(code) {
  const found = /^\s*(\d+)([A-G])\s*$/i.exec(code);
  if (!found) return null;
  const place = Number(found[1]) * 7 - 5 + 'EDCBAGF'.indexOf(found[2].toUpperCase());
  return place >= 0 && place <= LOWEST_STRING ? place : null;
}
const inOrder = places => distinct(places).sort((a, b) => a - b);
export const parseStrings = text => inOrder(text.split(',').map(stringOf).filter(p => p !== null));
export const asCodes = places => inOrder(places).map(codeOf).join(',');
/** "3C, 4F, 5G to 7C": three or more neighbours are given as a range. */
export function describeStrings(places) {
  const runs = [];
  for (const place of inOrder(places)) if (runs.at(-1)?.at(-1) === place - 1) runs.at(-1).push(place); else runs.push([place]);
  return runs.map(run => (run.length < 3 ? run.map(codeOf).join(', ') : `${codeOf(run[0])} to ${codeOf(run.at(-1))}`)).join(', ');
}
export const stringsOn = profile => Array.from({ length: Math.max(0, profile.bottomString - profile.topString + 1) }, (_, i) => profile.topString + i);
const FIRST_WIRE = stringOf('5G');
/** On a pedal harp everything from fifth octave G down is normally wire. Lever harps vary too much to guess. */
export const bassWires = profile => (profile.type === 'PEDAL' ? stringsOn(profile).filter(p => p >= FIRST_WIRE) : []);
/** A 47-string concert harp, or a 38-string lever harp. The harpist can change either end. */
export const withHarpType = (profile, type) => (type === profile.type ? profile : { ...profile, type, topString: type === 'LEVER' ? stringOf('1C') : 0, bottomString: type === 'LEVER' ? stringOf('6A') : LOWEST_STRING });
export const newProfile = equipmentId => ({ equipmentId, type: 'PEDAL', topString: 0, bottomString: LOWEST_STRING, toBuy: '', otherType: '' });

/** Long enough ahead to book a technician, who may only visit a few times a year. */
const CARE_NOTICE_DAYS = 28;
export const harpProfile = (data, id) => data.harpProfiles.find(p => p.equipmentId === id) ?? null;
export const careLog = (data, id) => data.careEntries.filter(e => e.equipmentId === id);
/** state is BOOKED, VISIT_PASSED, OVERDUE, SOON or FINE. */
export function jobStatus(data, job, today) {
  const dates = data.careEntries.filter(e => e.jobId === job.id).map(e => e.date), lastDone = dates.length ? Math.max(...dates) : null;
  const due = plusMonths(lastDone ?? job.countFrom, job.everyMonths), booked = job.bookedFor;
  const state = booked !== null ? (booked >= today ? 'BOOKED' : 'VISIT_PASSED') : due < today ? 'OVERDUE' : due <= today + CARE_NOTICE_DAYS ? 'SOON' : 'FINE';
  return { job, lastDone, due, state, needsAttention: ['SOON', 'OVERDUE', 'VISIT_PASSED'].includes(state) };
}
/** The harp's repeating work, soonest due first. */
export const jobsFor = (data, harpId, today) => sorted(data.careJobs.filter(j => j.equipmentId === harpId).map(j => jobStatus(data, j, today)), s => s.job.bookedFor ?? s.due);
/** "Was due Sat 3 Jan", "Booked for tomorrow". */
export function statusText({ job, due, state }, today) {
  if (state === 'BOOKED') return `Booked for ${inSentence(job.bookedFor, today)}`;
  if (state === 'VISIT_PASSED') return `Was booked for ${inSentence(job.bookedFor, today)}`;
  return `${state === 'OVERDUE' ? 'Was due' : 'Due'} ${inSentence(due, today)}`;
}
/** "Every 2 years", "Every 18 months". */
export const everyText = months => (months === 1 ? 'Every month' : months === 12 ? 'Every year' : months % 12 === 0 ? `Every ${months / 12} years` : `Every ${months} months`);
/** How long ago, roughly: "today", "3 weeks ago", "2 years ago". */
export function ago(day, today) {
  const days = today - day, months = monthsBetween(day, today), of = (n, unit) => `${n} ${unit}${n === 1 ? '' : 's'} ago`;
  if (days <= 0) return 'today';
  if (days < 14) return of(days, 'day');
  if (months < 2) return of(Math.floor(days / 7), 'week');
  return months < 24 ? of(months, 'month') : of(Math.floor(months / 12), 'year');
}
/** When each string was last replaced. A string that isn't here has never been logged. */
export function stringDates(log) {
  const dates = new Map();
  for (const entry of log) if (entry.kind === 'STRINGS') for (const place of parseStrings(entry.strings)) dates.set(place, Math.max(entry.date, dates.get(place) ?? entry.date));
  return dates;
}
/** Strings replaced three times in the last year outside planned work, which can mean something on the harp is cutting them. */
export function oftenBroken(log, today) {
  const since = plusYears(today, -1), counts = new Map();
  for (const entry of log) if (entry.kind === 'STRINGS' && entry.jobId === null && entry.date > since) for (const place of parseStrings(entry.strings)) counts.set(place, (counts.get(place) ?? 0) + 1);
  return [...counts].filter(([, n]) => n >= 3).map(([place]) => place).sort((a, b) => a - b);
}
export const careHeading = entry => entry.title.trim() || (entry.kind === 'STRINGS' ? 'Strings replaced' : CARE_KINDS[entry.kind]);
/** "3C, 4F", and who did it. */
export const careSummary = entry => filled([describeStrings(parseStrings(entry.strings)), entry.doneBy.trim() && `Done by ${entry.doneBy}`, entry.notes]).join('\n');
/** The people who have worked on any harp, latest first, to fill in the form. */
export const careHelpers = data => distinctBy(filled(data.careEntries.map(e => e.doneBy)), n => n.toLowerCase()).slice(0, 3);
/** Work most harps need, offered when care is first set up; the harpist can change or drop any of it. */
export function usualJobs(profile, today) {
  const job = (title, kind, everyMonths, strings = '') => ({ equipmentId: profile.equipmentId, title, kind, everyMonths, countFrom: today, bookedFor: null, strings });
  if (profile.type === 'PEDAL') return [job('Regulation', 'REGULATION', 12), job('New bass wires', 'STRINGS', 24, asCodes(bassWires(profile)))];
  return profile.type === 'LEVER' ? [job('Lever regulation', 'REGULATION', 36)] : [job('Check-up', 'OTHER', 12)];
}
/** The most pressing thing about any harp still owned, for a link to the care log. */
export function harpsSummary(data, today) {
  const harps = data.harps(), next = least(harps.flatMap(harp => jobsFor(data, harp.id, today).map(status => ({ harp, status }))), n => n.status.job.bookedFor ?? n.status.due);
  if (!harps.length) return 'Strings, regulation and repairs';
  if (!next) return harps.length === 1 ? harps[0].name : `${harps.length} harps`;
  return `${next.status.job.title} ${lower(statusText(next.status, today))}${harps.length === 1 ? '' : `, ${next.harp.name}`}`;
}

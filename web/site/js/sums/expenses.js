/* Purchases, trips and hours at home. The same as feature/expenses and feature/homehours on the phone. */
import { DAY, distinct, distinctBy, filled, groupBy, gstIn, inYear, percentOf, plusMonths, sorted, sum, yearOf } from '../formats.js';
import { CATEGORIES, isValidAbn, ownWords } from '../words.js';
import { playingMinutes, sameDrive, startOf, timeBlock, visits } from './planning.js';

/** The part of the price that was for the business, GST included. */
export const businessCents = item => percentOf(item.amountCents, item.businessPercent);
/** What counts as an expense at tax time: the business part, less any GST claimed back. */
export const deductibleCents = expense => businessCents(expense) - expense.gstCents;

/** Financial years with something recorded, and this one, newest first. */
export const yearsWith = (days, today) => [...new Set([...days, today].map(yearOf))].sort((a, b) => b - a);

/** How much of the price has GST in it. Food, some insurance and small suppliers often have none. */
export const GST_ON = { ALL: 'In the whole price', SOME: 'On some items', NONE: 'No GST' };
/** Only the GST that can be claimed back is stored, which is the business share of what was on the receipt. */
export const claimableGst = ({ on, receiptCents }, amountCents, percent) => (on === 'ALL' ? gstIn(percentOf(amountCents, percent)) : on === 'SOME' ? percentOf(receiptCents, percent) : 0);
export const tooMuchGst = ({ on, receiptCents }, amountCents) => on === 'SOME' && receiptCents > gstIn(amountCents);
/** Works back from what is stored, so a purchase opens the way it was entered. */
export function gstDraft(amountCents, percent, gstCents) {
  const receiptCents = percent === 0 ? 0 : Math.floor((gstCents * 200 + percent) / (2 * percent));
  if (gstCents === 0) return { on: 'NONE', receiptCents: 0 };
  return { on: gstCents === gstIn(percentOf(amountCents, percent)) ? 'ALL' : 'SOME', receiptCents };
}

/** What the ATO says about the categories people most often get wrong. */
export const HINTS = {
  CLOTHING: 'Costumes can be claimed. Everyday clothes usually can’t, even plain concert black.',
  INSURANCE: 'For your harp and your business. Car insurance is already part of a cents per km claim.',
  PARKING: 'Parking and tolls on business trips can be claimed as well as the kilometres.',
  PHONE: 'Keep something that shows how you worked out the business share, such as an itemised bill.',
  MUSICIANS: 'If you hire a musician yourself, you may have to pay super for them as well, even when they have an ABN. It must reach their fund within 7 business days of paying them. Over $75, make sure their invoice shows their ABN.',
  EQUIPMENT: 'This is saved in your equipment register, because costly gear may have to be claimed over several years.',
  OTHER: 'Leave out fuel, servicing and rego if you claim by the kilometre. The trip log covers them.',
};

const same = (a, b) => a.trim().toLowerCase() === b.trim().toLowerCase();
/** The latest expense from each supplier used before, newest first. */
export const suppliers = data => distinctBy(data.expenses.filter(e => e.supplier.trim()), e => e.supplier.trim().toLowerCase());
/** The latest expense from up to three suppliers that match what is being typed. */
export const pastSuppliers = (data, typed) => suppliers(data).filter(e => e.supplier.toLowerCase().includes(typed.trim().toLowerCase()) && !same(e.supplier, typed)).slice(0, 3);
const lastFrom = (data, supplier) => (supplier?.trim() ? suppliers(data).find(e => same(e.supplier, supplier)) : undefined);
export const usualShare = (data, supplier) => lastFrom(data, supplier)?.businessPercent ?? 100;
/** The ABN last kept for a supplier, or an empty text. */
export const abnOf = (data, supplier) => (supplier.trim() ? [...data.expenses, ...data.equipment].find(e => e.supplierAbn.trim() && same(e.supplier, supplier))?.supplierAbn ?? '' : '');

/** Over this, claiming the GST needs a tax invoice, and that shows the seller's ABN. */
const TAX_INVOICE_OVER_CENTS = 8_250;
export const needsAbn = (amountCents, gstCents) => gstCents > 0 && amountCents > TAX_INVOICE_OVER_CENTS;
export const purchases = data => data.equipment.filter(e => e.boughtDate !== null && e.amountCents > 0 && e.businessPercent > 0);
/** What the ATO expects a record of a purchase to have. */
const GAPS = {
  RECEIPT: item => item.receiptFile === null,
  SUPPLIER: item => !item.supplier.trim(),
  ABN: item => needsAbn(item.amountCents, item.gstCents) && !isValidAbn(item.supplierAbn),
};
/** Everything bought in a year that lacks one of these, oldest first. */
export const purchasesWith = (data, gap, year) => sorted([
  ...data.expenses.filter(e => inYear(e.date, year) && GAPS[gap](e)).map(e => ({ date: e.date, isEquipment: false, id: e.id })),
  ...purchases(data).filter(e => inYear(e.boughtDate, year) && GAPS[gap](e)).map(e => ({ date: e.boughtDate, isEquipment: true, id: e.id })),
], i => i.date, i => i.isEquipment, i => i.id);
/** The ones after this one. Going only forward means one that can't be fixed doesn't come round again. */
export function gapsAfter(data, gap, id, day) {
  const order = i => [i.date, i.isEquipment ? 1 : 0, i.id], isEquipment = Boolean(data.item(id)), here = [day, isEquipment ? 1 : 0, id];
  const later = i => { const at = order(i).findIndex((v, n) => v !== here[n]); return at >= 0 && order(i)[at] > here[at]; };
  return purchasesWith(data, gap, yearOf(day)).filter(later);
}
export const gapRoute = (item, gap) => `${item.isEquipment ? 'equipment' : 'expense'}/${item.id}/edit?fix=${gap}`;

/** Bills that come around regularly and should have arrived by now, longest overdue first. */
const HOW_OFTEN = [
  { label: 'Usually monthly', days: 30, slack: 5, months: 1 }, { label: 'Usually every 3 months', days: 91, slack: 12, months: 3 }, { label: 'Usually yearly', days: 365, slack: 25, months: 12 },
];
const FORGET_AFTER_DAYS = 60;
export function billsDue(data, today) {
  const groups = groupBy(data.expenses.filter(e => e.supplier.trim() && e.date <= today), e => `${e.supplier.trim().toLowerCase()}|${e.category}`);
  const bills = [...groups.values()].map(group => {
    const latest = sorted(group, e => -e.date), gaps = latest.slice(0, 2).flatMap((e, i) => (latest[i + 1] ? [e.date - latest[i + 1].date] : []));
    const often = HOW_OFTEN.find(o => gaps.length && gaps.every(gap => Math.abs(gap - o.days) <= o.slack) && (gaps.length === 2 || o.months === 12));
    return often && { last: latest[0], howOften: often.label, due: plusMonths(latest[0].date, often.months) };
  });
  return sorted(bills.filter(b => b && today >= b.due && today <= b.due + FORGET_AFTER_DAYS), b => b.due);
}

export const CATEGORY_ORDER = Object.keys(CATEGORIES);

// Trips. kmTenths is always the whole drive. The form asks for the distance each way on a return
// trip, because that is what a map shows. returnTrip is null for one logged before Harpy asked.

/** How far it is each way on a return trip, to the nearest 100 m, or the whole drive on any other. */
export const legTenths = trip => (trip.returnTrip ? Math.floor((trip.kmTenths + 1) / 2) : trip.kmTenths);
export const withLeg = (trip, tenths) => ({ ...trip, kmTenths: trip.returnTrip ? tenths * 2 : tenths });
/** It is still as far each way, so the total changes. A trip from before Harpy asked keeps its total, because the form used to ask for the whole drive. */
export const withReturn = (trip, back) => (trip.returnTrip === null ? { ...trip, returnTrip: back ? 1 : 0 } : withLeg({ ...trip, returnTrip: back ? 1 : 0 }, legTenths(trip)));
/** "Home to Fremantle", or nothing when it doesn't say where it ended. */
export const tripRoute = trip => (trip.toPlace.trim() ? filled([trip.fromPlace, trip.toPlace]).join(' to ') : '');
export const wayLabel = trip => (trip.returnTrip === null ? '' : trip.returnTrip ? 'Return' : 'One way');
/** Addresses are often typed over a few lines. */
export const onOneLine = text => filled(text.split('\n').map(line => line.trim().replace(/,+$/, ''))).join(', ');
export const trimmedTrip = trip => ({ ...trip, purpose: trip.purpose.trim(), fromPlace: onOneLine(trip.fromPlace), toPlace: onOneLine(trip.toPlace), car: trip.car.trim() });
const samePlace = (a, b) => onOneLine(a).toLowerCase() === onOneLine(b).toLowerCase();
export const placeOf = booking => filled([onOneLine(booking.venue), onOneLine(booking.address)]).join(', ');
/** Up to three different trips that were not for a booking, such as a regular rehearsal, newest first. */
export const pastTrips = (data, typed) => distinctBy(
  data.trips.filter(t => t.bookingId === null && t.purpose.toLowerCase().includes(typed.trim().toLowerCase())), t => `${t.purpose.trim().toLowerCase()}|${t.toPlace.trim().toLowerCase()}`).slice(0, 3);
/** Every car named so far, the usual one first. */
export const knownCars = data => distinctBy(filled([data.settings.defaultCar, ...data.trips.map(t => t.car)]), c => c.toLowerCase());
/** Whether it has happened and was probably driven to. */
const wasDrivenTo = (b, today) => b.date <= today && (b.status === 'CONFIRMED' || b.status === 'COMPLETED') && Boolean(b.returnKmTenths > 0 || b.venue.trim() || b.address.trim());
/** Bookings to log a drive for, newest first, with one for each visit, as five lessons at a school are one drive. */
export function bookingsWithoutTrip(data, today) {
  const logged = new Set(data.trips.map(t => t.bookingId)), driven = data.bookings.filter(b => wasDrivenTo(b, today));
  const ask = new Set(visits(driven).filter(visit => !visit.some(b => logged.has(b.id))).map(visit => {
    const left = visit.filter(b => !b.tripSkipped);
    return (left.find(b => b.returnKmTenths > 0) ?? left[0])?.id;
  }));
  return sorted(driven.filter(b => ask.has(b.id)), b => -b.date);
}
/** Every booking a drive could be for, newest first, even one that was marked as not driven or shares a visit. */
export function bookingsToDriveTo(data, today) {
  const logged = new Set(data.trips.map(t => t.bookingId));
  return sorted(data.bookings.filter(b => wasDrivenTo(b, today) && !logged.has(b.id)), b => -b.date);
}
/** Drives logged more than once for one visit, which would claim too much. */
export function extraDrives(data, trips) {
  const driven = distinct(trips.filter(t => t.kmTenths > 0 && t.returnTrip !== 0).map(t => { const b = data.booking(t.bookingId); return b?.date === t.date ? b : null; }).filter(Boolean));
  return sum(visits(driven), visit => visit.length - 1);
}
/** Where most of the last three trips there and back began. */
export function usualStart(data) {
  const starts = data.trips.filter(t => t.returnTrip !== 0 && t.fromPlace.trim()).slice(0, 3).map(t => onOneLine(t.fromPlace));
  const groups = [...groupBy(starts, s => s.toLowerCase()).values()];
  return groups.reduce((best, group) => (group.length > best.length ? group : best), [])[0] ?? 'Home';
}
const matchingPlaces = (typed, not, places) => distinctBy(
  places.map(onOneLine).filter(p => p && p.toLowerCase().includes(onOneLine(typed).toLowerCase()) && !samePlace(p, typed) && !samePlace(p, not)), p => p.toLowerCase()).slice(0, 3);
/** Up to three places to start from that match what is being typed: the business's own address, then the latest starts. */
export const startsLike = (data, typed, not = '') => matchingPlaces(typed, not, [data.settings.address, ...data.trips.map(t => t.fromPlace), ...(typed.trim() ? data.trips.map(t => t.toPlace) : [])]);
/** Up to three places to end at that match what is being typed. Bookings and clients are only searched once something is. */
export function endsLike(data, typed, booking, not = '') {
  const known = typed.trim() ? [...sorted(data.bookings, b => -b.date).map(placeOf), ...data.clients.map(c => c.address)] : [];
  return matchingPlaces(typed, not, [booking ? placeOf(booking) : '', data.client(booking?.clientId)?.address ?? '', ...data.trips.map(t => t.toPlace), ...known, ...data.trips.map(t => t.fromPlace)]);
}
/** The latest trip there and back to the same place, for a booking that doesn't say how far away it is. One from the usual start comes first. */
export function earlierTripTo(data, booking) {
  const place = placeOf(booking);
  if (!place) return null;
  const there = data.trips.filter(t => t.kmTenths > 0 && t.returnTrip !== 0 && [place, booking.venue, booking.address].some(p => p.trim() && samePlace(p, t.toPlace)));
  const start = usualStart(data);
  return there.find(t => samePlace(t.fromPlace, start)) ?? there[0] ?? null;
}
export const newTrip = (data, today) => ({ date: today, purpose: '', fromPlace: usualStart(data), toPlace: '', kmTenths: 0, car: knownCars(data)[0] ?? '', bookingId: null, returnTrip: 1 });
/** What a trip logged for a booking should say once the booking is put right, where it still says what the booking did. */
export const followingTrip = (trip, before, after) => ({
  ...trip, date: trip.date === before.date ? after.date : trip.date,
  toPlace: placeOf(before) && placeOf(after) && samePlace(trip.toPlace, placeOf(before)) ? placeOf(after) : trip.toPlace,
  kmTenths: after.returnKmTenths > 0 && trip.kmTenths === before.returnKmTenths ? after.returnKmTenths : trip.kmTenths,
});
/** A trip there and back, because that is how a booking's distance is entered. A distance from an earlier trip comes with where that one began. */
export function tripFrom(data, booking) {
  const earlier = booking.returnKmTenths > 0 ? null : earlierTripTo(data, booking), more = sameDrive(data, booking).length;
  return {
    date: booking.date, purpose: data.titleOf(booking) + (more ? ` and ${more} more` : ''), fromPlace: earlier?.fromPlace.trim() ? earlier.fromPlace : usualStart(data), toPlace: placeOf(booking),
    kmTenths: earlier?.kmTenths ?? booking.returnKmTenths, car: knownCars(data)[0] ?? '', bookingId: booking.id, returnTrip: 1,
  };
}

// Hours worked at home

/** Lessons of a year that have finished, look like they were at home, and haven't been counted or turned down yet. Oldest first. */
export function lessonsToCount(data, year, today, minute) {
  if (data.taxYearDetails.some(y => y.locked && y.financialYear === year)) return [];
  const answered = new Set(data.homeHours.map(h => h.bookingId));
  return sorted(data.bookings.filter(b => b.type === 'LESSON' && b.travelMinutes === 0 && b.returnKmTenths === 0 && inYear(b.date, year) && !answered.has(b.id) &&
    (b.status === 'CONFIRMED' || b.status === 'COMPLETED') && timeBlock(b).end <= today * DAY + minute), startOf);
}
/** Counts the ones at home. The rest are kept with no time against them, which is how Harpy knows not to ask again. */
export const hoursFromLessons = (lessons, atHome) => lessons.map(b => ({ date: b.date, minutes: atHome.has(b.id) ? playingMinutes(b) : 0, work: 'TEACHING', notes: '', bookingId: b.id, otherWork: '' }));
export const hoursIn = (data, year) => data.homeHours.filter(h => inYear(h.date, year) && h.minutes > 0);
/** The last few different amounts of time for this kind of work, for filling in the next one. */
export const usualMinutes = (data, work) => distinctBy(data.homeHours.filter(h => h.work === work && h.minutes > 0 && h.bookingId === null).map(h => h.minutes), m => m).slice(0, 3);
/** What the last entry was for, as a guess at the next one. */
export function usualWork(data) {
  const last = sorted(data.homeHours.filter(h => h.minutes > 0 && h.bookingId === null), h => h.id).at(-1);
  return { work: last?.work ?? 'PRACTICE', otherWork: last ? ownWords(last.work === 'OTHER', last.otherWork) : '' };
}
/** Hours worked at home on a day under other entries, to stop more than a day going into one. */
export const otherMinutesOn = (data, day, except) => sum(data.homeHours.filter(h => h.date === day && h.id !== except), h => h.minutes);

/*
 * What a booking's form does with the answers from Google Maps, kept apart from the screens so it can
 * be tested. The same as feature/maps/Drives.kt on the phone. A form here is {booking, lookup}, which
 * change together.
 */
import { asDuration, asKm } from '../formats.js';
import { onOneLine, usualStart } from './expenses.js';
import { atVenueOf, blockTime, timeBlock } from './planning.js';

const BOX = /\b(g?\.?p\.?\s*o\.?|post office|locked|private)\s*(box|bag)\b/i;
/** Trips often start at "Home", and invoices often have a PO box. Nobody can work out a drive from either. */
const onAStreet = address => /[0-9]/.test(address) && !BOX.test(address);
/** Where the harpist sets off from: what they told Harpy, or else where their trips start, or their own address. Blank when none of those will do. */
export const driveStart = data => onOneLine(data.settings.startAddress) || ([usualStart(data), onOneLine(data.settings.address)].find(onAStreet) ?? '');

/** One way, to the nearest minute and 100 metres, as Google Maps would show it. */
const minutesOf = drive => Math.floor((drive.seconds + 30) / 60), tenthsOf = drive => Math.floor((drive.metres + 50) / 100);
/** Nobody times a drive with a harp to the minute, so this allows up to the next five. */
export const allowMinutes = drive => Math.floor((drive.seconds + 299) / 300) * 5;
/** There and back, in tenths of a kilometre. */
export const returnTenths = drive => Math.floor((drive.metres * 2 + 50) / 100);

/**
 * What the look-ups on a form have come to. [choosing] was picked from Google's list, with its address still to come. [place] is the one
 * that was picked, and [placeAddress] is what it came with. [to] is where to work out the drive to, blank until somebody has said on this
 * form, and [answer] is {question, drive}, where drive is null when Google knows no way to drive there. [ownMinutes] and [ownKm] mean that
 * the harpist typed those figures on this form, so they stay. [lastTime] is what they allowed for the drive the last time they played there.
 */
export const NO_LOOKUP = { choosing: null, place: '', placeAddress: '', to: '', answer: null, ownMinutes: false, ownKm: false, lastTime: 0 };

/** [place] was picked from Google's list. A plain address isn't the name of a venue, so it only goes under Address. */
export function choose({ booking, lookup }, place, underAddress) {
  const name = place.named ? place.name : '';
  // Travel that was typed before there was anywhere to go is for this place. Otherwise it was for the last one.
  const first = !booking.address.trim() && !lookup.to;
  return {
    booking: { ...booking, venue: underAddress && booking.venue.trim() ? booking.venue : name, address: '' },
    lookup: { ...NO_LOOKUP, choosing: place, ownMinutes: lookup.ownMinutes && first, ownKm: lookup.ownKm && first },
  };
}
/** Google gave the [address] of the place that was picked. */
export function found(form, address) {
  const { booking, lookup } = form, place = lookup.choosing;
  if (!place) return form;
  const start = `${place.name}, `, only = address.startsWith(start) ? address.slice(start.length) : address;
  return { booking: { ...booking, address: only }, lookup: { ...lookup, choosing: null, place: place.id, placeAddress: only, to: only } };
}
/** The harpist has finished typing the address. More about the place that was picked, such as which gate, leaves the drive as it is. */
export function typedAddress(form) {
  const { booking, lookup } = form, address = onOneLine(booking.address), first = !lookup.to;
  if (address === lookup.to || (lookup.place && address.includes(lookup.placeAddress))) return form;
  return { booking, lookup: { ...NO_LOOKUP, to: address, ownMinutes: lookup.ownMinutes && first, ownKm: lookup.ownKm && first } };
}
/** The venue was filled in from an earlier booking there, with the travel that was right for it then. */
export const playedBefore = ({ booking }, past) => ({ booking: atVenueOf(booking, past), lookup: { ...NO_LOOKUP, to: onOneLine(past.address), lastTime: past.travelMinutes } });

/** What to ask Google now, or null when there is nothing to ask. [arrive] is as in timeBlock, and is null until somebody has chosen the day. */
export const question = ({ booking, lookup }, start, needsDate) => (start && lookup.to ? { from: start, to: lookup.to, place: lookup.place, arrive: needsDate ? null : timeBlock(booking).arrive } : null);
export const sameQuestion = (a, b) => Boolean(a && b) && ['from', 'to', 'place', 'arrive'].every(part => a[part] === b[part]);

/** Fills in the travel, and leaves what the harpist typed. */
export function answered({ booking, lookup }, answer) {
  const { drive } = answer, next = { ...lookup, answer };
  if (!drive) return { booking, lookup: next };
  return { booking: { ...booking, travelMinutes: lookup.ownMinutes ? booking.travelMinutes : allowMinutes(drive), returnKmTenths: lookup.ownKm ? booking.returnKmTenths : returnTenths(drive) }, lookup: next };
}
/** Whether the form says something else than Google does. */
export const differs = ({ booking, lookup: { answer } }) => Boolean(answer?.drive) && (allowMinutes(answer.drive) !== booking.travelMinutes || returnTenths(answer.drive) !== booking.returnKmTenths);
/** The harpist would rather have Google's figures than their own. */
export const takeGoogles = form => (form.lookup.answer ? answered({ ...form, lookup: { ...form.lookup, ownMinutes: false, ownKm: false } }, form.lookup.answer) : form);

/** What Google Maps said, beside the figures it was filled in from. */
export function driveWords({ answer, lastTime }) {
  if (!answer) return '';
  const { question: { from, arrive }, drive } = answer;
  if (!drive) return 'Google Maps knows no way to drive there. Check the address, or fill in the travel yourself.';
  return [
    `Google Maps says ${asDuration(minutesOf(drive))} and ${asKm(tenthsOf(drive))} each way from ${from}.`,
    arrive === null ? 'That’s without traffic. Choose the date to allow for it.' : drive.traffic ? `That’s in the usual traffic, to be there by ${blockTime(arrive)}.` : 'That’s without traffic.',
    drive.endUnsure && 'It only knew part of the address, so check that it’s right.',
    drive.startUnsure && 'It only knew part of the address you set off from.',
    lastTime > allowMinutes(drive) && `Last time you allowed ${asDuration(lastTime)}.`,
  ].filter(Boolean).join(' ');
}

const WEEK = 7 * 24 * 60, SOON = 5;
/**
 * When to leave to be there at [arrive] after driving for [minutes], in local minutes since 1970. Google only knows the traffic to come,
 * so a day that has gone is asked about as if it were still ahead.
 */
export function leavingAt(arrive, minutes, now) {
  const leave = arrive - minutes;
  return leave > now + SOON ? leave : leave + (Math.floor((now + SOON - leave) / WEEK) + 1) * WEEK;
}

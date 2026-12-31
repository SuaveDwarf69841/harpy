/*
 * What the price list charges. A package can cost a different amount on each harp, and the harpist's
 * PA goes on top. A booking remembers which harp, which package and what for the PA. Its fee starts as
 * the price of those, and from then on it is the harpist's to change. The same as
 * feature/invoices/Prices.kt on the phone.
 *
 * A price to choose is {item, harp, cents}, where the harp is null when the price is for any of them.
 */
import { asMoney, filled, lower } from '../formats.js';
import { HARP_TYPES, harpName } from '../words.js';
import { feeFrom } from './planning.js';

/** The harps that a booking can be on, and that a package can have a price for. */
export const HARPS = ['PEDAL', 'LEVER'];
/** What goes on the price list, before the harpist has said what it is. Clients see the PA by its name there. */
export const NEW_PACKAGE = { name: '', description: '', priceCents: 0, pedalCents: null, leverCents: null, isPa: 0 };
export const NEW_PA = { ...NEW_PACKAGE, name: 'PA system', isPa: 1 };

/** Whether it has a price for each harp, instead of one for both. */
export const isByHarp = item => item.pedalCents !== null || item.leverCents !== null;
/**
 * What it costs on [harp]. Null when it isn't offered on that one, and when the price depends on the harp but nobody has said which.
 * The first price is read from priceCents, which is where a Harpy that knows of only one would have changed it.
 */
export function priceOn(item, harp) {
  if (!isByHarp(item)) return item.priceCents;
  if (harp === 'PEDAL') return item.pedalCents === null ? null : item.priceCents;
  return harp !== 'LEVER' ? null : item.pedalCents === null ? item.priceCents : item.leverCents;
}
/** Has a price for each harp. It isn't offered on one without a price. */
export function byHarp(item, pedal, lever) {
  const [pedalCents, leverCents] = [pedal, lever].map(cents => (cents > 0 ? cents : null));
  return { ...item, priceCents: pedalCents ?? leverCents ?? 0, pedalCents, leverCents };
}

/** "Ceremony", or "Ceremony, pedal harp" when the price is for that harp. */
export const priceName = ({ item, harp }) => (harp ? `${item.name.trim()}, ${lower(HARP_TYPES[harp])}` : item.name.trim());
/** The prices to choose from for [harp]. Until the harpist says which one, a package that depends on it is there once for each. */
export const pricesOn = (items, harp) => items.flatMap(item => (!isByHarp(item) ? [{ item, harp: null, cents: item.priceCents }]
  : HARPS.filter(h => (!harp || h === harp) && priceOn(item, h) !== null).map(h => ({ item, harp: h, cents: priceOn(item, h) }))));
/** The packages that a booking can be priced from, which is all but the PA. */
export const packagePrices = (data, harp) => pricesOn(data.packages.filter(p => !p.isPa), harp);
/** The PA on the price list, or null until the harpist puts it there. */
export const paOf = data => data.packages.find(p => p.isPa) ?? null;
/** "$650.00", or a line for each harp that it has a price for. */
export const priceText = item => pricesOn([item], null).map(({ harp, cents }) => filled([harp && HARP_TYPES[harp], asMoney(cents)]).join(' ')).join('\n');

/** The fee and the PA together, which is what the client pays before travel. Null until there is a fee. */
export const agreedCents = booking => (booking.feeCents === null ? null : booking.feeCents + (booking.paCents ?? 0));
/** What the agreed amount is for and who named it, such as "Ceremony $650.00, PA $150.00" with "Quoted by you" under it. */
export function feeDetail(data, booking) {
  const what = data.packageOf(booking)?.name.trim(), pa = booking.paCents ?? 0;
  return filled([pa > 0 ? `${what ?? 'Fee'} ${asMoney(booking.feeCents)}, PA ${asMoney(pa)}` : what, feeFrom(booking)]).join('\n') || 'Fee';
}
/** "Pedal harp and PA", as far as the harpist has said. */
export const whatItTakes = booking => filled([harpName(booking), booking.paCents !== null && 'PA']).join(' and ');

/**
 * Plays it on [harp]. A fee straight from the price list follows, and one that the harpist changed stays.
 * It lets go of a package that isn't offered on this harp.
 */
export function withHarp(data, booking, harp) {
  const item = data.packageOf(booking);
  if (!item) return { ...booking, harp };
  const price = priceOn(item, harp);
  return { ...booking, harp, packageId: price === null ? null : item.id, feeCents: booking.feeCents === priceOn(item, booking.harp) ? price : booking.feeCents };
}
/** Prices it from the price list. With null it isn't from there any more, and a fee that the harpist changed stays. */
export function withPrice(data, booking, price) {
  // The harpist's own price is never what the client proposed.
  if (price) return { ...booking, harp: price.harp ?? booking.harp, packageId: price.item.id, feeCents: price.cents, feeProposed: 0 };
  const item = data.packageOf(booking);
  return { ...booking, packageId: null, feeCents: (item ? priceOn(item, booking.harp) : null) === booking.feeCents ? null : booking.feeCents };
}
/** Brings the PA, for what it costs on the price list, or leaves it at home. */
export const withPa = (data, booking, wanted) => ({ ...booking, paCents: wanted ? paOf(data)?.priceCents ?? 0 : null });

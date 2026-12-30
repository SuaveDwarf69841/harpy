/*
 * Asks Google Maps for places, addresses and drives, straight from this browser, with a key that the
 * harpist makes at Google. feature/maps/GoogleMaps.kt on the phone asks the same way. Harpy's own
 * server never sees any of it. Everything here can throw MapsTrouble.
 */
import { DAY, dateOf, dayOf, mod } from './formats.js';
import { leavingAt } from './sums/drives.js';

/** The parts of Google Maps that Harpy uses. Google switches on each one by itself, on its [page]. */
const part = (label, service) => ({ label, page: `https://console.cloud.google.com/apis/library/${service}` });
export const PLACES = part('Places API (New)', 'places.googleapis.com'), ADDRESSES = part('Geocoding API', 'geocoding-backend.googleapis.com'), DRIVES = part('Routes API', 'routes.googleapis.com');
/** Google's own pages about the harpist's key, checked in December 2026. The first makes a key that works straight away, and the second turns it into one that can be kept. */
export const PAGES = {
  DEMO: 'https://developers.google.com/maps/demo-key', KEEP: 'https://console.cloud.google.com/google/maps-apis/discover;setup=gmpDemo?ref=https://developers.google.com/maps/',
  LIMITS: 'https://console.cloud.google.com/project/_/google/maps-apis/quotas', KEYS: 'https://console.cloud.google.com/project/_/google/maps-apis/credentials',
};

/** Why Google Maps couldn't help, in words to show. */
const PROBLEMS = {
  OFFLINE: 'Harpy couldn’t reach Google Maps. Check that you’re online, then try again.',
  WRONG_KEY: 'Google didn’t accept the key. Check that you copied all of it, or make a new one.',
  NOT_ON: 'isn’t switched on yet.',
  NOT_ALLOWED: 'isn’t one of the services that this key may use.',
  NO_BILLING: 'Google wants a billing account before it lets this key be used.',
  WRONG_APP: 'The key is limited to another app or website. On Google’s page for the key, set its application restrictions to None.',
  USED_UP: 'You’ve used all the look-ups that your limit at Google allows for now. Type it in yourself, or try again tomorrow.',
  NOT_FOUND: 'Google Maps couldn’t find that address.',
  BUSY: 'Google Maps had a problem. Try again in a few minutes.',
};
/** Google's own names for what is wrong with a key, from its list of error reasons, and then what is left to go by. */
const REASONS = {
  API_KEY_INVALID: 'WRONG_KEY', CONSUMER_INVALID: 'WRONG_KEY', CONSUMER_SUSPENDED: 'WRONG_KEY', SERVICE_DISABLED: 'NOT_ON', API_KEY_SERVICE_BLOCKED: 'NOT_ALLOWED', ACCESS_DENIED: 'NOT_ALLOWED', BILLING_DISABLED: 'NO_BILLING',
  API_KEY_HTTP_REFERRER_BLOCKED: 'WRONG_APP', API_KEY_IP_ADDRESS_BLOCKED: 'WRONG_APP', API_KEY_ANDROID_APP_BLOCKED: 'WRONG_APP', API_KEY_IOS_APP_BLOCKED: 'WRONG_APP', RATE_LIMIT_EXCEEDED: 'USED_UP', RESOURCE_QUOTA_EXCEEDED: 'USED_UP',
};
const CODES = { 400: 'NOT_FOUND', 401: 'WRONG_KEY', 403: 'NOT_ALLOWED', 404: 'NOT_FOUND', 429: 'USED_UP' };

export class MapsTrouble extends Error {
  constructor(problem, of) { super(problem); Object.assign(this, { problem, part: of }); }
  /** Whether the other parts may work all the same. */
  get onlyPart() { return this.problem === 'NOT_ON' || this.problem === 'NOT_ALLOWED'; }
  get text() { return this.onlyPart ? `${this.part.label} ${PROBLEMS[this.problem]}` : PROBLEMS[this.problem]; }
  /** Whether the harpist puts it right on the Google Maps screen. */
  get needsKey() { return this.onlyPart || ['WRONG_KEY', 'NO_BILLING', 'WRONG_APP'].includes(this.problem); }
  /** Google's page for putting it right, and what to call it. */
  get page() { return { NOT_ON: [this.part.page, 'Switch it on'], NOT_ALLOWED: [PAGES.KEYS, 'Open your keys'], WRONG_APP: [PAGES.KEYS, 'Open your keys'], NO_BILLING: [PAGES.KEEP, 'Add a billing account'] }[this.problem]; }
}
/** Anything else that went wrong is ours to fix, but the harpist can only try again. */
export const asTrouble = e => { if (e instanceof MapsTrouble) return e; console.error(e); return new MapsTrouble('BUSY', PLACES); };

const GEOCODING = 'https://geocode.googleapis.com/v4/geocode', WHERE = 'languageCode=en-AU&regionCode=au', IN_AUSTRALIA = { languageCode: 'en-AU', regionCode: 'au' };
const PATIENCE = 12_000;
/** The most that Google allows. Places further away still come up, after the near ones. */
const NEAR_METRES = 50_000;
/** Someone may paste a whole email here by mistake. */
const LONGEST = 200;

async function ask(of, key, address, fields, body) {
  // Whatever else was pasted by mistake can't be sent at all.
  if (!/^[!-~]+$/.test(key)) throw new MapsTrouble('WRONG_KEY', of);
  const headers = { 'X-Goog-Api-Key': key, ...(fields && { 'X-Goog-FieldMask': fields }), ...(body && { 'Content-Type': 'application/json' }) };
  let reply, said;
  try {
    reply = await fetch(address, { method: body ? 'POST' : 'GET', headers, body: body && JSON.stringify(body), cache: 'no-store', credentials: 'omit', referrerPolicy: 'no-referrer', signal: AbortSignal.timeout(PATIENCE) });
    said = await reply.text();
  } catch { throw new MapsTrouble('OFFLINE', of); }
  try { said = JSON.parse(said); } catch { said = null; }
  if (reply.ok && said) return said;
  const reason = [said?.error?.details ?? []].flat().find(d => d.reason)?.reason;
  throw new MapsTrouble(reply.ok ? 'BUSY' : REASONS[reason] ?? CODES[reply.status] ?? 'BUSY', of);
}

/** Everybody Harpy writes to knows which country it is. */
const withoutCountry = text => text.replace(/Australia$/, '').replace(/[ ,]+$/, '');
/** Somewhere without a street address, such as a paddock, gets a code that means nothing to people: "XH2M+8C Caversham WA". */
const PLUS_CODE = /^[2-9CFGHJMPQRVWX]{4,8}\+[2-9CFGHJMPQRVWX]{2,3},? /;

/** Up to five places that match [typed], with the ones around [near] first: {id, name, area, named}. A plain address or a suburb has no name of its own. */
export async function placesLike(key, typed, near = null) {
  const { suggestions = [] } = await ask(PLACES, key, 'https://places.googleapis.com/v1/places:autocomplete', '', { input: typed.slice(0, LONGEST), ...IN_AUSTRALIA, ...(near && { locationBias: { circle: { center: near, radius: NEAR_METRES } } }) });
  return suggestions.flatMap(({ placePrediction: place }) => {
    const words = place?.structuredFormat, id = place?.placeId, name = words?.mainText?.text || place?.text?.text, kinds = place?.types ?? [];
    return id && name ? [{ id, name, area: withoutCountry(words?.secondaryText?.text ?? ''), named: kinds.includes('establishment') || kinds.includes('point_of_interest') }] : [];
  });
}
/** The postal address of a [place] from placesLike. Unlike the rest of what Google knows about a place, this may be kept. */
export async function addressOf(key, place) {
  const { formattedAddress = '' } = await ask(ADDRESSES, key, `${GEOCODING}/places/${encodeURIComponent(place)}?${WHERE}`, 'formattedAddress'), address = withoutCountry(formattedAddress.replace(PLUS_CODE, ''));
  if (!address) throw new MapsTrouble('NOT_FOUND', ADDRESSES);
  return address;
}
/** Where an [address] is, or null if Google doesn't know it. */
async function spotOf(key, address) {
  try {
    const { results = [] } = await ask(ADDRESSES, key, `${GEOCODING}/address/${encodeURIComponent(address.slice(0, LONGEST))}?${WHERE}`, 'results.location'), { latitude, longitude } = results[0]?.location ?? {};
    return Number.isFinite(latitude) && Number.isFinite(longitude) ? { latitude, longitude } : null;
  } catch (e) { if (e.problem === 'NOT_FOUND') return null; throw e; }
}
/** Google doesn't let these be kept, so it only ever stays in memory. */
let known = null;
/** Where to look first for places: around [start]. It is found once, and does without when that doesn't work. */
export async function near(key, start) {
  if (!start) return null;
  if (known?.start !== start) try { known = { start, spot: await spotOf(key, start) }; } catch { return null; }
  return known.spot;
}

/** The usual drive for someone [leaving] then, or whatever the traffic when that is null. Null when there is no way to drive there. Each end is {address, place}, and a place that was chosen on Google Maps comes first. */
async function driveBetween(key, from, to, leaving = null) {
  const end = ({ address, place }) => (place ? { placeId: place } : { address });
  const reply = await ask(DRIVES, key, 'https://routes.googleapis.com/directions/v2:computeRoutes', 'routes.duration,routes.distanceMeters,fallbackInfo,geocodingResults.origin.partialMatch,geocodingResults.destination.partialMatch', {
    origin: end(from), destination: end(to), travelMode: 'DRIVE', ...(leaving ? { routingPreference: 'TRAFFIC_AWARE_OPTIMAL', departureTime: leaving.toISOString() } : { routingPreference: 'TRAFFIC_UNAWARE' }), ...IN_AUSTRALIA, units: 'METRIC',
  });
  const route = reply.routes?.[0], seconds = Math.trunc(parseFloat(route?.duration)), ends = reply.geocodingResults;
  if (!route) return null;
  // A number of seconds with an s after it. Google leaves out a distance of 0.
  if (!Number.isFinite(seconds)) throw new MapsTrouble('BUSY', DRIVES);
  return { seconds, metres: route.distanceMeters ?? 0, traffic: Boolean(leaving) && reply.fallbackInfo?.routingMode !== 'FALLBACK_TRAFFIC_UNAWARE', startUnsure: Boolean(ends?.origin?.partialMatch), endUnsure: Boolean(ends?.destination?.partialMatch) };
}
/** Local minutes since 1970, as the sums have them, and the moment that they are here. */
const minutesAt = d => dayOf(d.getFullYear(), d.getMonth() + 1, d.getDate()) * DAY + d.getHours() * 60 + d.getMinutes();
const momentAt = minutes => { const { year, month, day } = dateOf(Math.floor(minutes / DAY)), minute = mod(minutes, DAY); return new Date(year, month - 1, day, Math.floor(minute / 60), minute % 60); };
/** Somewhere to start, because Google wants to know when they leave and the form only knows when they arrive. Traffic hardly changes in [CLOSE] minutes. */
const GUESS = 30, CLOSE = 15;
/** The drive for a [question] from sums/drives.js. Asks once more if it takes so long that they would leave in other traffic. */
export async function driveFor(key, { from, to, place, arrive }, now = new Date()) {
  const ends = [{ address: from }, { address: to, place }];
  if (arrive === null) return driveBetween(key, ...ends);
  const by = async minutes => {
    // It may have been the time that Google didn't like, and not the address.
    try { return await driveBetween(key, ...ends, momentAt(leavingAt(arrive, minutes, minutesAt(now)))); } catch (e) { if (e.problem !== 'NOT_FOUND') throw e; return driveBetween(key, ...ends); }
  };
  const first = await by(GUESS), minutes = Math.floor((first?.seconds + 30) / 60);
  return !first?.traffic || Math.abs(minutes - GUESS) <= CLOSE ? first : await by(minutes) ?? first;
}

/** What doesn't work with this key, trying each part once. Nothing at all is good news. */
export async function check(key) {
  const tries = [() => placesLike(key, 'Perth Concert Hall'), () => spotOf(key, 'Perth WA'), () => driveBetween(key, { address: 'Perth WA' }, { address: 'Fremantle WA' }, new Date(Date.now() + 86_400_000))], found = [];
  for (const attempt of tries) {
    const trouble = await attempt().then(() => null, asTrouble);
    // Anything else would go wrong for the other parts too.
    if (trouble && !trouble.onlyPart) return [trouble];
    if (trouble) found.push(trouble);
  }
  return found;
}
/** Shows a place that was picked from Google Maps, as Google's own list calls it by [id]. */
export const placeOnMap = (name, id) => `https://www.google.com/maps/search/?api=1&query=${encodeURIComponent(name)}&query_place_id=${encodeURIComponent(id)}`;

/* What the website asks Google Maps, and what it does with the answers. GoogleMapsTest.kt and DrivesTest.kt check the same on the phone. */
import test, { beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dayOf } from '../site/js/formats.js';
import { ADDRESSES, DRIVES, MapsTrouble, PAGES, addressOf, asTrouble, check, driveFor, near, placeOnMap, placesLike } from '../site/js/maps.js';
import { NO_LOOKUP, answered, choose, differs, driveStart, driveWords, found, playedBefore, question, takeGoogles, typedAddress } from '../site/js/sums/drives.js';
import { FakeGoogle, refusal } from './google.mjs';

// When somebody leaves is a time where they are.
process.env.TZ = 'Australia/Perth';
const home = '1 Example Street, Fremantle WA 6160', saturday = dayOf(2027, 1, 30), now = new Date(2026, 11, 30, 9, 0);
let google;
beforeEach(() => { google = new FakeGoogle(); globalThis.fetch = google.fetch; });
const last = () => google.asked.at(-1), leaving = () => google.bodies('computeRoutes').map(b => b.departureTime ?? null);
const trouble = async work => { try { await work(); } catch (e) { assert.ok(e instanceof MapsTrouble, e); return e; } throw new Error('It worked.'); };

// Asking

test('places that match what was typed', async () => {
  assert.deepEqual(await near(google.key, home), { latitude: -32.05, longitude: 115.75 });
  assert.equal(last().address, 'https://geocode.googleapis.com/v4/geocode/address/1%20Example%20Street%2C%20Fremantle%20WA%206160?languageCode=en-AU&regionCode=au');
  assert.equal(last().headers['X-Goog-FieldMask'], 'results.location', 'only what is needed is paid for');
  await near(google.key, home);
  assert.equal(google.asked.length, 1, 'found once');

  assert.deepEqual(await placesLike(google.key, 'banksia b', await near(google.key, home)), [{ id: 'ChIJbarn', name: 'Banksia Barn', area: '3210 Example Road, Caversham WA', named: true }]);
  assert.deepEqual(last().body, { input: 'banksia b', languageCode: 'en-AU', regionCode: 'au', locationBias: { circle: { center: { latitude: -32.05, longitude: 115.75 }, radius: 50000 } } });
  assert.equal((await placesLike(google.key, '12 sample'))[0].named, false, 'a street address has no name of its own');
  assert.ok(!('locationBias' in last().body), 'nowhere to look near');
  assert.deepEqual(await placesLike(google.key, 'zzz'), []);
  assert.equal(await near(google.key, 'nowhere at all'), null);
});

test('an address to keep', async () => {
  assert.equal(await addressOf(google.key, 'ChIJbarn'), '3210 Example Rd, Caversham WA 6055');
  assert.deepEqual([last().address, last().headers['X-Goog-FieldMask']], ['https://geocode.googleapis.com/v4/geocode/places/ChIJbarn?languageCode=en-AU&regionCode=au', 'formattedAddress']);
  assert.equal(await addressOf(google.key, 'ChIJpaddock'), 'Caversham WA', 'a code for a place without a street means nothing to people');
  assert.equal((await trouble(() => addressOf(google.key, 'ChIJgone'))).problem, 'NOT_FOUND', 'it has closed since');
});

test('the traffic is for when they leave', async () => {
  const asked = { from: home, to: '3210 Example Rd, Caversham WA 6055', place: 'ChIJbarn', arrive: saturday * 1440 + 14 * 60 + 15 };
  assert.deepEqual(await driveFor(google.key, asked, now), { seconds: 1_975, metres: 31_240, traffic: true, startUnsure: false, endUnsure: false });
  assert.deepEqual(last().body, {
    origin: { address: home }, destination: { placeId: 'ChIJbarn' }, travelMode: 'DRIVE', routingPreference: 'TRAFFIC_AWARE_OPTIMAL', departureTime: '2027-01-30T05:45:00.000Z', languageCode: 'en-AU', regionCode: 'au', units: 'METRIC',
  });
  assert.equal(leaving().length, 1, 'half an hour is close enough');

  google.asked = [];
  google.seconds = 7_200;
  await driveFor(google.key, asked, now);
  assert.deepEqual(leaving(), ['2027-01-30T05:45:00.000Z', '2027-01-30T04:15:00.000Z'], 'two hours is not');

  google.asked = [];
  await driveFor(google.key, { ...asked, place: '', arrive: null }, now);
  assert.deepEqual([leaving(), last().body.routingPreference, last().body.destination], [[null], 'TRAFFIC_UNAWARE', { address: asked.to }], 'nobody has chosen the day');

  google.asked = [];
  await driveFor(google.key, { ...asked, arrive: dayOf(2026, 11, 28) * 1440 + 14 * 60 + 15 }, now);
  assert.equal(leaving()[0], '2027-01-02T05:45:00.000Z', 'a Saturday in November is asked about as the next Saturday');
});

test('what else Google can say about a drive', async () => {
  const asked = { from: home, to: 'Caversham', place: '', arrive: saturday * 1440 + 855 }, drive = () => driveFor(google.key, asked, now);
  google.beside = { fallbackInfo: { routingMode: 'FALLBACK_TRAFFIC_UNAWARE', reason: 'SERVER_ERROR' }, geocodingResults: { origin: { partialMatch: true }, destination: {} } };
  assert.deepEqual(await drive(), { seconds: 1_975, metres: 31_240, traffic: false, startUnsure: true, endUnsure: false }, 'Google went without');
  google.instead.computeRoutes = { status: 200, body: '{}' };
  assert.equal(await drive(), null, 'an island');
  google.instead.computeRoutes = { status: 200, body: '{"routes":[{"duration":"0s"}]}' };
  assert.deepEqual([(await drive()).seconds, (await drive()).metres], [0, 0], 'next door');
  google.instead.computeRoutes = { status: 200, body: '{"routes":[{}]}' };
  assert.equal((await trouble(drive)).problem, 'BUSY');

  // It may be the time that Google doesn't like, and not the address.
  delete google.instead.computeRoutes;
  const { answer } = google;
  google.answer = (method, address, headers, body) => (body.includes('departureTime') ? refusal(400, '', 'Timestamp must be set to a future time.') : answer.call(google, method, address, headers, body));
  google.beside = {};
  assert.equal((await drive()).traffic, false);
});

test('what goes wrong is said', async () => {
  const said = (code, reason) => { google.instead.autocomplete = refusal(code, reason); return trouble(() => placesLike(google.key, 'barn')); };
  assert.equal((await trouble(() => placesLike('something-else', 'barn'))).problem, 'WRONG_KEY');
  const before = google.asked.length;
  for (const pasted of ['', '“Key”', 'Key\nKey']) assert.equal((await trouble(() => placesLike(pasted, 'barn'))).problem, 'WRONG_KEY');
  assert.equal(google.asked.length, before, 'what can’t be a key isn’t sent');

  const off = await said(403, 'SERVICE_DISABLED'), blocked = await said(403, 'API_KEY_SERVICE_BLOCKED');
  assert.deepEqual([off.text, off.page[0], off.needsKey], ['Places API (New) isn’t switched on yet.', 'https://console.cloud.google.com/apis/library/places.googleapis.com', true]);
  assert.deepEqual([blocked.text, blocked.page[0], blocked.needsKey], ['Places API (New) isn’t one of the services that this key may use.', PAGES.KEYS, true]);
  for (const [code, reason, problem, needsKey] of [[403, 'BILLING_DISABLED', 'NO_BILLING', true], [403, 'API_KEY_HTTP_REFERRER_BLOCKED', 'WRONG_APP', true], [429, 'RATE_LIMIT_EXCEEDED', 'USED_UP', false], [429, '', 'USED_UP', false], [503, '', 'BUSY', false]]) {
    const e = await said(code, reason);
    assert.deepEqual([e.problem, e.needsKey, Boolean(e.text)], [problem, needsKey, true]);
  }
  google.instead.autocomplete = { status: 200, body: '<html>Sign in to this Wi-Fi</html>' };
  assert.equal((await trouble(() => placesLike(google.key, 'barn'))).problem, 'BUSY');
  google.lost = true;
  assert.equal((await trouble(() => placesLike(google.key, 'barn'))).problem, 'OFFLINE');
  assert.equal(await near(google.key, 'Somewhere new'), null, 'it can do without');
  google.lost = false;
  assert.deepEqual(await near(google.key, 'Somewhere new'), { latitude: -32.05, longitude: 115.75 }, 'and looks again next time');
});

test('a key is tried on every part', async () => {
  assert.deepEqual(await check(google.key), []);
  assert.deepEqual(google.asked.map(a => new URL(a.address).host), ['places.googleapis.com', 'geocode.googleapis.com', 'routes.googleapis.com']);
  google.instead = { geocode: refusal(403, 'SERVICE_DISABLED'), computeRoutes: refusal(403, 'API_KEY_SERVICE_BLOCKED') };
  assert.deepEqual((await check(google.key)).map(t => [t.part, t.problem]), [[ADDRESSES, 'NOT_ON'], [DRIVES, 'NOT_ALLOWED']]);
  google.asked = [];
  assert.deepEqual((await check('wrong')).map(t => t.problem), ['WRONG_KEY'], 'said once, and not for each part');
  assert.equal(google.asked.length, 1);
});

test('the browser lets it ask Google, and nobody else', async () => {
  await check(google.key);
  const [, allowed] = /connect-src ([^;]+);/.exec(readFileSync(new URL('../site/_headers', import.meta.url), 'utf8'));
  assert.deepEqual(allowed.split(' ').sort(), ["'self'", ...google.asked.map(a => new URL(a.address).origin)].sort());
});

// What a form does with the answers

const barn = { id: 'ChIJbarn', name: 'Banksia Barn', area: '3210 Example Road, Caversham WA', named: true }, barnAddress = '3210 Example Rd, Caversham WA 6055', drive = { seconds: 1_975, metres: 31_240, traffic: true, startUnsure: false, endUnsure: false };
const start = { booking: { date: saturday, startMinute: 900, endMinute: 960, travelMinutes: 30, setupMinutes: 45, returnKmTenths: 0, venue: '', address: '', accessNotes: '' }, lookup: NO_LOOKUP };
const edit = (form, more) => ({ ...form, booking: { ...form.booking, ...more } }), travel = ({ booking: b }) => [b.travelMinutes, b.returnKmTenths];
const driven = (form, d = drive) => answered(form, { question: question(form, home, false), drive: d }), chosen = () => found(choose(start, barn, false), barnAddress);

test('where they set off from', () => {
  const from = (address = '', own = '', trips = []) => driveStart({ settings: { address, startAddress: own }, trips: trips.map(fromPlace => ({ fromPlace, returnTrip: 1 })) });
  assert.equal(from(), '');
  assert.equal(from('1 Example Street,\nFremantle WA 6160'), home);
  assert.equal(from(home, '', ['12 Sample Street, Fremantle']), '12 Sample Street, Fremantle');
  assert.equal(from(home, '', ['Home']), home, 'nobody can work out a drive from Home');
  for (const box of ['PO Box 12, Fremantle WA 6959', 'P.O. Box 12, Fremantle', 'GPO Box 12, Perth', 'Locked Bag 5, Perth']) assert.equal(from(box), '', box);
  assert.equal(from(home, 'The Studio, Example Lane', ['12 Sample Street']), 'The Studio, Example Lane', 'what they told Harpy comes first');
});

test('a place from the list fills in everything', () => {
  const choosing = choose(edit(start, { venue: 'banks' }), barn, false);
  assert.deepEqual([choosing.booking.venue, choosing.booking.address, question(choosing, home, false)], ['Banksia Barn', '', null], 'its address is still to come');
  const there = found(choosing, `Banksia Barn, ${barnAddress}`);
  assert.equal(there.booking.address, barnAddress, 'the name isn’t said twice');
  assert.deepEqual(question(there, home, false), { from: home, to: barnAddress, place: 'ChIJbarn', arrive: saturday * 1440 + 855 });
  assert.equal(question(there, '', false), null, 'nobody knows where from');
  assert.equal(question(there, home, true).arrive, null, 'nor when, so there is no traffic');
  const done = driven(there);
  assert.deepEqual([travel(done), differs(done)], [[35, 625], false], '32 min 55 s is 35 minutes, and 31.24 km is 62.5 there and back');
  assert.equal(driveWords(done.lookup), `Google Maps says 33 min and 31.2 km each way from ${home}. That’s in the usual traffic, to be there by 2:15 pm.`);
});

test('a street address is not a venue', () => {
  const street = { id: 'ChIJstreet', name: '12 Sample Street', area: 'Fremantle WA', named: false }, venue = (typed, place, under) => choose(edit(start, { venue: typed }), place, under).booking.venue;
  assert.equal(venue('12 sam', street, false), '');
  assert.equal(venue('Priya’s garden', street, true), 'Priya’s garden', 'one that was named stays');
  assert.equal(venue('', barn, true), 'Banksia Barn', 'a place found under Address names the venue too');
  assert.equal(venue('The barn', barn, true), 'The barn', 'unless it has a name');
});

test('an address can be typed', () => {
  const typed = edit(start, { address: '5/12 Sample Street,\nFremantle' }), asked = question(typedAddress(typed), home, false);
  assert.equal(question(typed, home, false), null, 'nothing is asked while they type');
  assert.deepEqual([asked.to, asked.place], ['5/12 Sample Street, Fremantle', '']);
  assert.equal(question(typedAddress(edit(driven(typedAddress(typed)), { address: '' })), home, false), null, 'blank again');
  const gate = edit(driven(chosen()), { address: `${barnAddress}, use the back gate` });
  assert.equal(typedAddress(gate), gate, 'more about the same place');
  assert.equal(typedAddress(edit(gate, { address: '7 Example Road' })).lookup.place, '', 'another place');
  const late = { ...edit(choose(start, barn, false), { address: '7 Example Road' }), lookup: { ...choose(start, barn, false).lookup, choosing: null } };
  assert.equal(found(late, barnAddress), late, 'they typed one themselves while it was on its way');
});

test('what the harpist typed stays', () => {
  const own = { booking: { ...start.booking, travelMinutes: 50 }, lookup: { ...NO_LOOKUP, ownMinutes: true } }, typed = driven(found(choose(own, barn, false), barnAddress)), slower = { ...drive, seconds: 2_500 };
  assert.deepEqual([travel(typed), differs(typed)], [[50, 625], true], 'the kilometres weren’t typed');
  assert.deepEqual(travel(takeGoogles(typed)), [35, 625]);
  assert.equal(driven(takeGoogles(typed), slower).booking.travelMinutes, 45, 'from now on Google’s are kept up with');
  assert.equal(driven(typed, slower).booking.travelMinutes, 50, 'a later time doesn’t change it');
  assert.equal(driven(found(choose(typed, { ...barn, id: 'ChIJhall', name: 'Hall' }, false), 'Sample Ave')).booking.travelMinutes, 35, 'but it was for the last place');
});

test('a venue from before is asked about again', () => {
  const past = { ...start.booking, date: saturday - 90, venue: 'Banksia Barn', address: '3210 Example Road,\nCaversham', travelMinutes: 60, returnKmTenths: 600, accessNotes: 'Ramp' }, before = playedBefore(start, past), then = driven(before);
  assert.deepEqual([travel(before), before.booking.accessNotes], [[60, 600], 'Ramp'], 'right away, as it was then');
  assert.deepEqual(travel(then), [35, 625]);
  assert.match(driveWords(then.lookup), /Last time you allowed 1 hr\.$/);
  assert.doesNotMatch(driveWords(driven(playedBefore(start, { ...past, travelMinutes: 35 })).lookup), /Last time/, 'only when it was more');
});

test('a link to the place on Google Maps, and a mistake of our own', t => {
  assert.equal(placeOnMap('Banksia Barn, 3210 Example Rd', 'ChIJbarn'), 'https://www.google.com/maps/search/?api=1&query=Banksia%20Barn%2C%203210%20Example%20Rd&query_place_id=ChIJbarn');
  const log = t.mock.method(console, 'error', () => {});
  assert.equal(asTrouble(new TypeError('x is undefined')).problem, 'BUSY');
  assert.equal(log.mock.callCount(), 1);
});

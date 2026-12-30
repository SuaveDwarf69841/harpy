/* Answers as Google Maps does, for tests. The shapes are the ones in Google's own documentation, and the places are invented. The same as FakeGoogle.kt in the app's tests. */

const json = (body, status = 200) => ({ status, body: JSON.stringify(body) });
export const refusal = (code, reason, message = 'No.') => json({
  error: { code, message, status: 'INVALID_ARGUMENT', ...(reason && { details: [{ '@type': 'type.googleapis.com/google.rpc.ErrorInfo', reason, domain: 'googleapis.com' }, { '@type': 'type.googleapis.com/google.rpc.LocalizedMessage', locale: 'en-US', message }] }) },
}, code);
const place = (id, name, area, address, ...types) => ({ id, name, area: `${area}, Australia`, address: `${address}, Australia`, types });
const KNOWN = [
  place('ChIJbarn', 'Banksia Barn', '3210 Example Road, Caversham WA', '3210 Example Rd, Caversham WA 6055', 'event_venue', 'point_of_interest', 'establishment'),
  place('ChIJhall', 'Banksia Community Hall and Performing Arts Centre', 'Sample Avenue, Wanneroo WA', 'Sample Ave, Wanneroo WA 6065', 'community_center', 'establishment', 'point_of_interest'),
  place('ChIJstreet', '12 Sample Street', 'Fremantle WA', '12 Sample St, Fremantle WA 6160', 'premise', 'geocode', 'street_address'),
  place('ChIJpaddock', 'Banksia Paddock', 'Caversham WA', '4X7Q+GH Caversham WA', 'point_of_interest', 'establishment'),
];

export class FakeGoogle {
  key = 'Key-that-works_123';
  /** How long and far it is to anywhere, and what else Google says beside the route. */
  seconds = 1_975;
  metres = 31_240;
  beside = {};
  /** Whether there is no signal. */
  lost = false;
  /** An answer to give instead of the usual one, by part of the address. */
  instead = {};
  /** {method, address, headers, body} of everything that was asked. */
  asked = [];
  bodies(service) { return this.asked.filter(a => a.address.includes(service)).map(a => a.body); }

  /** The {status, body} for one request. */
  answer(method, address, headers, text) {
    const body = text ? JSON.parse(text) : null, { origin, pathname } = new URL(address), path = decodeURIComponent(pathname.split('/v4/geocode/')[1] ?? ''), given = Object.entries(headers).find(([name]) => name.toLowerCase() === 'x-goog-api-key')?.[1];
    this.asked.push({ method, address, headers, body });
    if (given !== this.key) return refusal(400, 'API_KEY_INVALID', 'API key not valid. Please pass a valid API key.');
    const other = Object.entries(this.instead).find(([part]) => address.includes(part))?.[1];
    if (other) return other;
    if (`${method} ${origin}${pathname}` === 'POST https://places.googleapis.com/v1/places:autocomplete') return this.#places(body.input);
    if (`${method} ${origin}${pathname}` === 'POST https://routes.googleapis.com/directions/v2:computeRoutes') return json({ routes: [{ distanceMeters: this.metres, duration: `${this.seconds}s` }], ...this.beside });
    if (method !== 'GET' || origin !== 'https://geocode.googleapis.com') return { status: 404, body: '<html>Not found</html>' };
    if (path.startsWith('address/')) return json(path.includes('nowhere') ? {} : { results: [{ location: { latitude: -32.05, longitude: 115.75 } }] });
    const known = KNOWN.find(p => `places/${p.id}` === path);
    return known ? json({ formattedAddress: known.address }) : refusal(404, '', 'Requested entity was not found.');
  }
  #places(typed) {
    const found = KNOWN.filter(p => p.name.toLowerCase().includes(typed.toLowerCase())).map(p => ({
      placePrediction: { place: `places/${p.id}`, placeId: p.id, text: { text: `${p.name}, ${p.area}`, matches: [{ endOffset: typed.length }] }, structuredFormat: { mainText: { text: p.name, matches: [{ endOffset: typed.length }] }, secondaryText: { text: p.area } }, types: p.types },
    }));
    return json(found.length ? { suggestions: found } : {});
  }
  /** In place of the browser's own. */
  fetch = async (address, { method = 'GET', headers = {}, body } = {}) => {
    if (this.lost) throw new TypeError('Failed to fetch');
    const { status, body: said } = this.answer(method, address, headers, body);
    return new Response(said, { status });
  };
}

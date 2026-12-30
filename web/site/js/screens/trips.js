/* The trip log: where each drive started and ended, how far it was, and whether it was there and back. */
import { Button, Chips, Choice, Confirm, DateField, DeleteButton, Empty, Fact, Field, KmField, Panel, Quiet, Row, Rows, Screen, SectionTitle, Suggestions, html, useDraft, useHarpy, useState } from '../ui.js';
import { asKm, asShortDate, distinctBy, groupBy, inYear, monthLabel, sum, yearLabel } from '../formats.js';
import { bookingsToDriveTo, bookingsWithoutTrip, earlierTripTo, endsLike, knownCars, legTenths, newTrip, onOneLine, pastTrips, startsLike, tripFrom, tripRoute, trimmedTrip, wayLabel, withLeg, withReturn, yearsWith } from '../sums/expenses.js';
import { sameDrive } from '../sums/planning.js';
import { CAR_CAP_TENTHS, carClaims } from '../sums/tax.js';
import { Missing } from './missing.js';
import { DELETED_NOTE } from './parts.js';
import { KEEP_RECORDS, YearField, useYear } from './spending.js';

export function Trips({ year: first }) {
  const { data, today, act, go } = useHarpy(), [year, setYear] = useYear('trips', first), [all, setAll] = useState(false), [asking, setAsking] = useState(false);
  const trips = data.trips.filter(t => inYear(t.date, year)), everyMissing = bookingsWithoutTrip(data, today), missing = everyMissing.filter(b => inYear(b.date, year)), ready = missing.map(b => tripFrom(data, b)).filter(t => t.kmTenths > 0);
  return html`<${Screen} title="Trip log" back="money" add=${{ label: 'Add trip', run: () => go('trip/new') }}>
    <${YearField} year=${year} years=${yearsWith([...data.trips, ...everyMissing].map(t => t.date), today)} onChange=${y => { setYear(y); setAll(false); }} />
    ${trips.length > 0 && html`<${Panel}>${carClaims(data, year).map(c => html`<${Fact} strong label=${c.car} value=${asKm(c.drivenTenths)} /><progress class=${c.overCap && 'over'} max=${CAR_CAP_TENTHS} value=${c.claimedTenths}></progress>
        <${Quiet}>${c.overCap ? `${asKm(c.drivenTenths - CAR_CAP_TENTHS)} over the 5,000 km a year you can claim by the kilometre. Ask your accountant about a logbook instead.` : `${asKm(CAR_CAP_TENTHS - c.drivenTenths)} left of the 5,000 km a year you can claim by the kilometre.`}<//>`)}
      <${Quiet}>This limit is for cars. A van or ute that carries a tonne or more is claimed on its actual costs.<//><//>`}
    ${missing.length > 0 && html`<${SectionTitle} action=${ready.length > 1 && html`<${Button} kind="plain" onClick=${() => setAsking(true)}>Add ${ready.length} trips<//>`}>Bookings without a trip<//>
      <${Rows}>${(all ? missing : missing.slice(0, 3)).map(b => { const { kmTenths: far, purpose } = tripFrom(data, b); return html`<${Row} key=${b.id} title=${purpose} detail=${[asShortDate(b.date, today), b.venue].filter(t => t.trim()).join(', ')} trailing="Add trip" under=${far > 0 && asKm(far)} string=${b.type.toLowerCase()} href=${`#/trip/new?booking=${b.id}`} />`; })}<//>
      ${!all && missing.length > 3 && html`<${Button} kind="plain" onClick=${() => setAll(true)}>Show all ${missing.length}<//>`}`}
    ${!trips.length && html`<${Empty} title=${`No trips in ${yearLabel(year)}`}>${missing.length ? 'Choose a booking above to add its trip, or add another drive for the business.' : 'Add each drive for the business. Bookings you have driven to will be suggested here.'}<//>`}
    ${[...groupBy(trips, t => monthLabel(t.date))].map(([month, list]) => html`<${SectionTitle} action=${html`<b>${asKm(sum(list, t => t.kmTenths))}</b>`}>${month}<//><${Rows}>${list.map(t => html`<${Row} key=${t.id} title=${t.purpose} detail=${[asShortDate(t.date, today), tripRoute(t)].filter(Boolean).join(', ')} trailing=${asKm(t.kmTenths)} under=${wayLabel(t)} href=${`#/trip/${t.id}`} />`)}<//>`)}
    ${asking && html`<${Confirm} title=${`Add ${ready.length} trips?`} yes="Add trips" onClose=${() => setAsking(false)} onYes=${() => { setAsking(false); act(s => ready.forEach(t => s.put('trips', trimmedTrip(t)))); }}>
      Each one is logged as a return trip. It takes the date and place from its booking, and the distance from the booking or your last trip there. Only add them if you drove your own car to all of them.<//>`}<//>`;
}
const routeBetween = (from, to) => `https://www.google.com/maps/dir/?api=1&destination=${encodeURIComponent(to)}${from && from.toLowerCase() !== 'home' ? `&origin=${encodeURIComponent(from)}` : ''}`;
/** Takes an address or the name of a place, and offers ones used before. */
const PlaceField = ({ label, value, known, onChange, help }) => html`<div class="lines"><${Field} label=${label} lines=${2} capitals="words" value=${value} onChange=${onChange} help=${help} /><${Suggestions} words=${known} onPick=${onChange} /></div>`;

export function EditTrip({ id, booking }) {
  const { data, today, finish, remove, act, goBack } = useHarpy(), stored = data.trips.find(t => t.id === id), [tried, setTried] = useState(false);
  // [untyped] is how it was filled in, before anything is typed over it. Trying one way and then return gives back the same total.
  const [form, edit] = useDraft(() => { const start = stored ?? (data.booking(booking) ? tripFrom(data, data.booking(booking)) : newTrip(data, today)); return { trip: start, untyped: start, typed: false }; }, stored);
  if (id && !stored) return html`<${Missing} />`;
  const { trip, untyped, typed } = form, set = change => edit({ trip: { ...trip, ...change } }), fillIn = t => edit({ trip: t, untyped: t, typed: false });
  const linked = data.booking(trip.bookingId), choices = distinctBy([...(linked ? [linked] : []), ...bookingsToDriveTo(data, today)], b => b.id), same = data.trips.find(t => t.bookingId !== null && t.bookingId === trip.bookingId && t.id !== id), leg = legTenths(trip);
  const problem = !trip.purpose.trim() ? 'Say what the trip was for' : !trip.kmTenths ? 'Enter how far you drove' : '', earlier = !id && linked && linked.returnKmTenths === 0 ? earlierTripTo(data, linked) : null, past = !id && trip.bookingId === null && !trip.kmTenths ? pastTrips(data, trip.purpose) : [], nameOf = t => [t.purpose, t.toPlace].filter(w => w.trim()).join(', ');
  const save = () => { setTried(true); if (!problem) finish(s => s.put('trips', trimmedTrip(trip)), null, 'trips'); };
  const from = onOneLine(trip.fromPlace), to = onOneLine(trip.toPlace);
  return html`<${Screen} title=${id ? 'Edit trip' : 'New trip'} back="trips" save=${{ label: 'Save trip', run: save, problem: tried && problem }}>
    ${choices.length > 0 && html`<${Choice} label="Booking" value=${linked?.id ?? null} choices=${[[null, 'Not for a booking'], ...choices.map(b => [b.id, `${asShortDate(b.date, today)}, ${data.titleOf(b)}`])]}
      onChange=${b => (b === null || id ? set({ bookingId: b }) : fillIn({ ...tripFrom(data, data.booking(b)), car: trip.car }))} />`}
    ${same && html`<${Rows}><${Row} title="This booking already has a trip" detail=${`${asShortDate(same.date, today)}, ${asKm(same.kmTenths)}. Choose this to open it.`} string="warning" href=${`#/trip/${same.id}`} /><//>`}
    ${!id && linked && !linked.tripSkipped && !same && html`<div><${Button} kind="plain" onClick=${async () => { if ((await act(s => [linked, ...sameDrive(data, linked)].forEach(b => s.put('bookings', { id: b.id, tripSkipped: 1 })))).done) goBack('trips'); }}>I didn’t drive to this one<//></div>`}
    <${Field} label="Purpose" value=${trip.purpose} onChange=${purpose => set({ purpose })} help="Such as the performance, rehearsal or repair it was for" error=${tried && !trip.purpose.trim() && 'Say what the trip was for'} />
    <${Suggestions} words=${past.map(nameOf)} onPick=${w => { const p = past.find(t => nameOf(t) === w); fillIn({ ...p, id: undefined, date: trip.date, returnTrip: p.returnTrip ?? 1 }); }} />
    <${DateField} label="Date" day=${trip.date} onChange=${date => set({ date })} />${trip.date > today && html`<${Quiet}>This date hasn’t happened yet.<//>`}
    <${SectionTitle}>Where<//>
    <${PlaceField} label="Start address or place" value=${trip.fromPlace} known=${startsLike(data, trip.fromPlace === untyped.fromPlace ? '' : trip.fromPlace, trip.fromPlace)} onChange=${fromPlace => set({ fromPlace })} />
    <${PlaceField} label="End address or place" value=${trip.toPlace} known=${endsLike(data, trip.toPlace, linked, trip.fromPlace)} onChange=${toPlace => set({ toPlace })} />
    ${to && html`<div><${Button} kind="plain" icon="place" href=${routeBetween(from, to)}>See how far it is in Maps<//></div>`}
    <${SectionTitle}>How far<//>
    <${Chips} label="There and back, or one way" value=${trip.returnTrip === null ? null : Boolean(trip.returnTrip)} choices=${[[false, 'One way'], [true, 'Return trip']]} onChange=${back => edit({ trip: typed ? withReturn(trip, back) : { ...trip, returnTrip: back ? 1 : 0, kmTenths: withReturn(untyped, back).kmTenths } })} />
    <${KmField} label=${trip.returnTrip ? 'Distance each way' : 'Distance driven'} tenths=${leg} onChange=${t => { if (t !== leg) edit({ trip: withLeg(trip, t), typed: true }); }} error=${tried && !trip.kmTenths && 'Enter how far you drove'} help=${trip.returnTrip === null && 'The whole trip, there and back'} />
    ${trip.returnTrip > 0 && trip.kmTenths > 0 && html`<${Panel}><${Fact} strong label="Total, there and back" value=${asKm(trip.kmTenths)} /><//>`}
    ${earlier && earlier.kmTenths === trip.kmTenths && html`<${Quiet}>The same as your trip there on ${asShortDate(earlier.date, today)}.<//>`}
    <${Field} label="Car" capitals="words" value=${trip.car} onChange=${car => set({ car })} help="Each car has its own 5,000 km limit" /><${Suggestions} words=${knownCars(data).filter(c => c.toLowerCase() !== trip.car.trim().toLowerCase()).slice(0, 3)} onPick=${car => set({ car })} />
    ${id && html`<${DeleteButton} label="Delete trip" title="Delete this trip?" onDelete=${() => remove(`Trip, ${stored.purpose}`, s => s.remove('trips', id), 'trips')}>${KEEP_RECORDS} ${DELETED_NOTE}<//>`}<//>`;
}

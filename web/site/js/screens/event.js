/*
 * A booking laid out like an event in Google Calendar: the colour it has in the calendar beside its name,
 * then an icon for each kind of detail. For its own page, and for the card that opens over the calendar.
 */
import { Button, Icon, Labelled, Quiet, cx, html, useHarpy } from '../ui.js';
import { asFullDate, asMoney, asShortDate, filled } from '../formats.js';
import { BOOKING_STATUSES, genreList, genreNames, harpName, ownWords, typeName } from '../words.js';
import { clock, daySteps, playingTimes, runOf } from '../sums/planning.js';
import { agreedCents, feeDetail, whatItTakes } from '../sums/prices.js';
import { ContactButtons, mapOf } from './parts.js';

/** The class that colours something by how sure a booking is: red once confirmed, pink for an enquiry and grey when it is over. */
export const paintOf = booking => `is-${booking.status.toLowerCase()}`;

/** What it is and when. [status] says how sure it is as well, where there is nothing else that does. */
export function EventHead({ booking, status }) {
  const { data, today } = useHarpy(), run = runOf(data.bookings, booking), words = ownWords(booking.type === 'OTHER', booking.otherType);
  return html`<div class="eventhead"><i class=${cx('dot', paintOf(booking))}></i><div>
    <h2>${data.titleOf(booking)}</h2><p>${asFullDate(booking.date, today)}</p><p>${playingTimes(booking)}</p>
    ${status && html`<${Quiet}>${BOOKING_STATUSES[booking.status]}<//>`}
    ${words && booking.title.trim() && html`<${Quiet}>${typeName(booking)}<//>`}
    ${run.length > 1 && html`<${Quiet}>${typeName(booking)} ${run.findIndex(b => b.id === booking.id) + 1} of ${run.length}, until ${asShortDate(run.at(-1).date, today)}<//>`}</div></div>`;
}

const Detail = ({ icon, what, children }) => html`<div class="eventfact"><${Icon} name=${icon} label=${what} /><div>${children}</div></div>`;
/** A detail with more behind it. */
const DetailLink = ({ title, detail, href }) => html`<a class="detaillink" href=${href}><span><b>${title}</b>${detail && html`<small>${detail}</small>`}</span><${Icon} name="right" /></a>`;
const isAhead = b => b.status === 'ENQUIRY' || b.status === 'CONFIRMED';
/** Lessons are usually charged from the price list, and a gift isn't charged at all. */
const wantsFee = b => b.type !== 'LESSON' && !b.noCharge && isAhead(b);

/** Everything that is known about it, and somewhere to add what isn't. Until there is a harp it asks for one, as long as there is still time to load the right one. */
export function EventFacts({ booking: b }) {
  const { data } = useHarpy(), venue = b.venue.trim(), address = b.address.trim(), client = data.client(b.clientId), edit = `#/booking/${b.id}/edit`;
  const written = [['Details', b.runningOrder], ['Dress code', b.dressCode], ['Getting the harp in', b.accessNotes], ['Notes', b.notes]].filter(([, text]) => text.trim());
  return html`<${Detail} icon="clock" what="Times"><${DayPlan} booking=${b} /><//>
    ${(venue || address) && html`<${Detail} icon="place" what="Where">${venue && html`<b>${venue}</b>`}${address && html`<p class="words-only">${address}</p>`}
      <div class="buttons-row"><${Button} icon="place" href=${mapOf(filled([venue, address]).join(', '))}>Directions<//></div><//>`}
    <${Detail} icon="person" what="Client">${client ? html`<${DetailLink} title=${client.name} detail=${filled([client.phone, client.email]).join('\n')} href=${`#/client/${client.id}`} /><${ContactButtons} client=${client} />`
      : html`<${DetailLink} title="No client yet" detail="Add one to send a quote or invoice" href=${edit} />`}<//>
    ${!harpName(b) && isAhead(b) && b.type !== 'LESSON' ? html`<${Detail} icon="harp" what="Harp"><${DetailLink} title="No harp chosen" detail=${b.paCents === null ? 'Say which one you’re playing' : 'Bringing the PA'} href=${edit} /><//>`
      : whatItTakes(b) && html`<${Detail} icon="harp" what="Harp"><b>${whatItTakes(b)}</b><//>`}
    ${genreNames(b) && html`<${Detail} icon="music" what="Music"><b>${genreNames(b)}</b><small>${genreList(b).length === 1 ? 'Genre requested' : 'Genres requested'}</small><//>`}
    ${b.feeCents !== null ? html`<${Detail} icon="money" what="Fee"><b>${asMoney(agreedCents(b))}</b><small>${feeDetail(data, b)}</small><//>`
      : wantsFee(b) && !data.invoicesCovering(b.id).length && html`<${Detail} icon="money" what="Fee"><${DetailLink} title="No fee yet" detail=${b.status === 'ENQUIRY' ? 'Add what you quoted, or what the client proposed' : 'Add what you agreed on'} href=${edit} /><//>`}
    <${Detail} icon="notes" what="Description">${written.length ? written.map(([label, text]) => html`<${Labelled} label=${label}>${text.trim()}<//>`)
      : html`<${DetailLink} title="Add a description" detail="Details, dress code, getting the harp in and notes" href=${edit} />`}<//>`;
}
/** The day from leaving to getting home, hung on one string in the booking's colour. */
export function DayPlan({ booking }) {
  const steps = daySteps(booking);
  return html`<div class=${cx('plan', paintOf(booking))}>${steps.map((s, i) => { const last = i === steps.length - 1 && 'last'; return html`
    <time>${clock(booking, s.at)}</time><span class=${cx('knot', s.playing && 'playing', last)}></span><div class=${cx(last, !s.length && 'gap')}>${s.label}${s.length && html`<small>${s.length}</small>`}</div>`; })}</div>`;
}
/** Names what a booking runs into once travel and setup are counted. */
export function ClashText({ clashes }) {
  const { data } = useHarpy();
  return clashes.length > 0 && html`<p class="error">Overlaps with ${data.titleOf(clashes[0])}${clashes.length === 1 ? '' : clashes.length === 2 ? ' and 1 other' : ` and ${clashes.length - 1} others`}</p>`;
}

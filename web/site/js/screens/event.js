/*
 * A booking laid out like an event in Google Calendar: the colour it has in the calendar beside its name,
 * then an icon for each kind of detail. For its own page, and for the card that opens over the calendar.
 */
import { Button, Icon, Labelled, Quiet, cx, html, useHarpy } from '../ui.js';
import { isPaidByAnother, payerOf } from '../data.js';
import { asFullDate, asMoney, asShortDate, filled } from '../formats.js';
import { BOOKING_STATUSES, genreList, genreNames, ownWords, typeName } from '../words.js';
import { nameAndBusiness } from '../sums/clients.js';
import { clock, daySteps, feeFrom, playingTimes, runOf } from '../sums/planning.js';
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
/** Lessons are usually charged from the price list, and a gift isn't charged at all. */
const wantsFee = b => b.type !== 'LESSON' && !b.noCharge && (b.status === 'ENQUIRY' || b.status === 'CONFIRMED');

/** Everything that is known about it, and somewhere to add what isn't. */
export function EventFacts({ booking: b }) {
  const { data } = useHarpy(), venue = b.venue.trim(), address = b.address.trim(), client = data.client(b.clientId), payer = isPaidByAnother(b) ? data.client(payerOf(b)) : null, edit = `#/booking/${b.id}/edit`;
  const written = [['Details', b.runningOrder], ['Dress code', b.dressCode], ['Getting the harp in', b.accessNotes], ['Notes', b.notes]].filter(([, text]) => text.trim());
  return html`<${Detail} icon="clock" what="Times"><${DayPlan} booking=${b} /><//>
    ${(venue || address) && html`<${Detail} icon="place" what="Where">${venue && html`<b>${venue}</b>`}${address && html`<p class="words-only">${address}</p>`}
      <div class="buttons-row"><${Button} icon="place" href=${mapOf(filled([venue, address]).join(', '))}>Directions<//></div><//>`}
    <${Detail} icon="person" what=${payer ? 'Booked by' : 'Client'}>${client ? html`<${DetailLink} title=${client.name} detail=${filled([payer && 'Booked you', client.phone, client.email]).join('\n')} href=${`#/client/${client.id}`} /><${ContactButtons} client=${client} />`
      : payer ? html`<${DetailLink} title="Who booked you?" detail="Nobody chosen yet" href=${edit} />` : html`<${DetailLink} title="No client yet" detail="Add one to send a quote or invoice" href=${edit} />`}<//>
    ${payer && html`<${Detail} icon="newExpense" what="Invoice goes to"><${DetailLink} title=${nameAndBusiness(payer)} detail=${filled(['Gets the invoice', payer.invoiceEmail.trim() || payer.email]).join('\n')} href=${`#/client/${payer.id}`} /><//>`}
    ${genreNames(b) && html`<${Detail} icon="music" what="Music"><b>${genreNames(b)}</b><small>${genreList(b).length === 1 ? 'Genre requested' : 'Genres requested'}</small><//>`}
    ${b.feeCents !== null ? html`<${Detail} icon="money" what="Fee"><b>${asMoney(b.feeCents)}</b><small>${feeFrom(b) || 'Fee'}</small><//>`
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

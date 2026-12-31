/* What is next and when to leave, the week ahead, and whatever needs attention. */
import { IconButton, Button, Figure, Panel, QuickActions, Row, Rows, Screen, SectionTitle, cx, html, useHarpy, useState } from '../ui.js';
import { DAY, asFullDate, asMoney, asRelativeDate, asTime, dateOf, shortWeekday, sum, upper, yearLabel, yearOf } from '../formats.js';
import { receivedByMonth, unpaidInvoices } from '../sums/billing.js';
import { needsAttention, packingProgress } from '../sums/attention.js';
import { harpsSummary } from '../sums/care.js';
import { onMyWay } from '../sums/followups.js';
import { firstMove, isActive, notOver, upcoming } from '../sums/planning.js';
import { harpName } from '../words.js';
import { Harp } from '../harp.js';
import { GigsRow } from './gigs.js';
import { BookingRow, MessageDialog, mapOf } from './parts.js';

/** How many of the next bookings are named at the top. The list under it starts after them. */
const NAMED = 3;

export function Home() {
  const { data, today, minute } = useHarpy(), ahead = notOver(upcoming(data.bookings, today), today, minute), attention = needsAttention(data, today, minute), year = yearOf(today), harps = data.harps();
  return html`<${Screen} title=${data.settings.businessName.trim() || 'Harpy'} wide cover=${html`<${Cover} ahead=${ahead} />`} actions=${html`<span class="phone-only"><${IconButton} icon="people" label="Clients" href="#/clients" /><${IconButton} icon="search" label="Search" href="#/search" /><${IconButton} icon="settings" label="Settings" href="#/settings" /></span>`}>
    <div class="columns" style="margin-top: 16px">
      <div>
        ${(attention.length > 0 || !data.settings.businessName.trim()) && html`<${SectionTitle}>Needs attention<//><${Rows}>
          ${!data.settings.businessName.trim() && html`<${Row} title="Add your business details" detail="Your name, ABN and bank details go on every invoice." href="#/settings" />`}
          ${attention.map(a => html`<${Row} key=${a.route + a.title} title=${a.title} detail=${a.detail} href=${`#/${a.route}`} string=${a.urgent ? 'error' : 'warning'} />`)}<//>`}
        ${ahead.length > NAMED && html`<${SectionTitle} action=${html`<${Button} kind="plain" href="#/calendar">Calendar<//>`}>After that<//>
          <${Rows}>${ahead.slice(NAMED, NAMED + 5).map(b => html`<${BookingRow} key=${b.id} booking=${b} short />`)}<//>`}
        ${!attention.length && ahead.length <= NAMED && data.settings.businessName.trim() && html`<${SectionTitle}>Needs attention<//><p class="quiet">Nothing right now.</p>`}
      </div>
      <div>
        <${QuickActions} actions=${[{ label: 'New booking', icon: 'newBooking', href: '#/booking/new' }, { label: 'New invoice', icon: 'newInvoice', href: '#/invoice/new' }, { label: 'New expense', icon: 'newExpense', href: '#/expense/new' }]} />
        <${SectionTitle}>Projects<//><${Rows}><${GigsRow} /><//>
        <${SectionTitle}>Money<//>
        <${Panel} href="#/money"><div class="figures">
          <${Figure} label="Still owed to you" value=${asMoney(sum(unpaidInvoices(data, today), s => s.owingCents))} />
          <${Figure} label=${`Received in ${yearLabel(year)}`} value=${asMoney(sum(receivedByMonth(data, year), m => m.cents))} />
        </div><//>
        <${Rows}><${Row} title=${harps.length === 1 ? 'Your harp' : 'Your harps'} detail=${harpsSummary(data, today)} href=${harps.length === 1 ? `#/harp/${harps[0].id}` : '#/harps'} /><//>
      </div>
    </div><//>`;
}

function Cover({ ahead }) {
  const { data, today, minute } = useHarpy(), [telling, setTelling] = useState(false), next = ahead.slice(0, NAMED), [first] = next, way = first && onMyWay(data, first, today * DAY + minute);
  // The message opens outside the cover, whose pale words can't be read on it.
  return html`<section class="cover"><div class="inner">
    ${first ? html`<div class="left named">${next.map(b => html`<${Named} key=${b.id} booking=${b} />`)}</div>` : html`<div class="left"><h2>No bookings coming up</h2><p class="under">Add a wedding, event or lesson and it will show here.</p></div>`}
    <${Harp} />
    <div class="wide-left">${first && html`<p class="leave">${firstMove(data, first, today)}</p><${Shortcuts} booking=${first} tell=${way && (() => setTelling(true))} />`}<${WeekAhead} ahead=${ahead} /></div>
  </div></section>
  ${telling && way && html`<${MessageDialog} title=${way.label} client=${data.client(first.clientId)} subject=${way.subject} message=${way.text} onClose=${() => setTelling(false)} />`}`;
}
/** What a booking is called, with the details that matter most under it. Where it is stays on its own page. */
function Named({ booking: b }) {
  // "Pedal harp, not confirmed yet". The harp is there once one has been chosen for the booking.
  const { data, today } = useHarpy(), under = upper([harpName(b), b.status === 'ENQUIRY' && 'not confirmed yet'].filter(Boolean).join(', '));
  return html`<a href=${`#/booking/${b.id}`}><h2>${data.titleOf(b)}</h2><p class="tempo">${asRelativeDate(b.date, today)}, ${asTime(b.startMinute)}</p>${under && html`<p class="under">${under}</p>`}</a>`;
}
/** What the harpist reaches for on the day, without opening the booking first. */
function Shortcuts({ booking: b, tell }) {
  const { data } = useHarpy(), place = [b.venue, b.address].map(t => t.trim()).filter(Boolean).join(', '), packing = packingProgress(data, b.id);
  return html`<div class="chips">
    ${place && html`<a class="chip" href=${mapOf(place)} target="_blank" rel="noopener">Directions</a>`}
    ${tell && html`<button class="chip" onClick=${tell}>On my way</button>`}
    ${packing.total > 0 && html`<a class="chip" href=${`#/packing/${b.id}`}>${packing.isDone ? 'All packed' : `Packed ${packing.packed} of ${packing.total}`}</a>`}
    <a class="chip" href=${`#/set-list/${b.id}`}>${b.type === 'LESSON' ? 'Music' : 'Set list'}</a>
  </div>`;
}
/** Seven days from today on one string, as an octave is seven notes, with a bead for each booking. An open bead isn't confirmed yet. */
function WeekAhead({ ahead }) {
  const { data, today } = useHarpy();
  return html`<div class="week">${[...Array(7).keys()].map(i => {
    const day = today + i, bookings = ahead.filter(b => b.date === day), done = i === 0 && data.bookings.some(b => b.date === day && isActive(b));
    const spoken = `${asFullDate(day, today)}. ${bookings.length ? bookings.map(b => `${data.titleOf(b)}, ${asTime(b.startMinute)}`).join('. ') : done ? 'Nothing more today' : 'Nothing booked'}`;
    return html`<a class=${cx(i === 0 && 'on', bookings.length > 0 && 'busy')} href=${bookings.length === 1 ? `#/booking/${bookings[0].id}` : `#/calendar?day=${day}`} aria-label=${spoken} title=${spoken}>
      <small>${i === 0 ? 'Today' : shortWeekday(day)}</small><b>${dateOf(day).day}</b>
      <span class="beads">${bookings.slice(0, 3).map(b => html`<i class=${cx('bead', b.status === 'ENQUIRY' && 'open')} style=${{ '--string': `var(--hero-${b.type.toLowerCase()})` }}></i>`)}</span></a>`;
  })}</div>`;
}

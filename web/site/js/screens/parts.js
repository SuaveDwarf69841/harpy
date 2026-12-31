/* Pieces that several screens share: clients to choose, messages to send, and rows for a booking or an invoice. */
import { Button, Dialog, Field, Panel, QuickActions, Row, SearchBox, html, useCopy, useHarpy, useState } from '../ui.js';
import { asMoney, asRelativeDate, asTime, filled } from '../formats.js';
import { signOff } from '../data.js';
import { BOOKING_STATUSES, KINDS, abnProblem } from '../words.js';
import { STATES, summarise } from '../sums/billing.js';
import { NO_DETAILS } from '../actions.js';
import { readyMessages } from '../sums/followups.js';
import { worksFor } from '../sums/clients.js';
import { isActive, tellSummary, tellTitle } from '../sums/planning.js';

export const DELETED_NOTE = 'You can undo it straight afterwards. A connected phone also keeps it under Recently deleted for 7 days.';

// Clients

export function matching(clients, text, students = []) {
  const wanted = text.trim().toLowerCase(), has = t => t.toLowerCase().includes(wanted);
  if (!wanted) return clients;
  const digits = /\p{L}/u.test(wanted) ? '' : wanted.replace(/\D/g, '');
  return clients.filter(c => has(c.name) || has(c.greetingName) || has(c.businessName) || has(c.email) || has(c.invoiceEmail) || students.some(s => s.clientId === c.id && has(s.name)) || (digits && [c.phone, c.abn].some(n => n.replace(/\D/g, '').includes(digits))));
}
/** [address] may be a list of them. */
export const mailto = (address, subject = '', body = '') => `mailto:${[address].flat().map(a => encodeURIComponent(a).replaceAll('%40', '@')).join(',')}${subject || body ? `?subject=${encodeURIComponent(subject)}&body=${encodeURIComponent(body)}` : ''}`;
export const mapOf = place => `https://www.google.com/maps/dir/?api=1&destination=${encodeURIComponent(place)}`;
/** Call, text and email, for whichever of those details the client has. */
export function ContactButtons({ client }) {
  const phone = client.phone.replace(/[^\d+]/g, ''), ways = [phone && { label: 'Call', icon: 'call', href: `tel:${phone}` }, phone && { label: 'Text', icon: 'sms', href: `sms:${phone}` }, client.email.trim() && { label: 'Email', icon: 'mail', href: mailto(client.email.trim()) }].filter(Boolean);
  return ways.length > 0 && html`<${QuickActions} actions=${ways} />`;
}
/** Says so when another client already has this name, so the same person isn't added twice. [beside] is another new one on the same form. */
function NameField({ client, onChange, error, beside }) {
  const { data } = useHarpy(), name = client.name.trim().toLowerCase(), same = name && [...data.clients.filter(c => c.id !== client.id), beside].find(c => c?.name.trim().toLowerCase() === name);
  return html`<${Field} label="Name" capitals="words" value=${client.name} onChange=${name => onChange({ name })} error=${error} help=${same && `You already have a client called ${same.name.trim()}.`} />`;
}
/** Name, phone and email, shared by the client form and the new client on a booking. */
export const ClientBasics = ({ client, onChange, nameError }) => html`<${NameField} client=${client} onChange=${onChange} error=${nameError} />
  <${Field} label="Phone" type="tel" value=${client.phone} onChange=${phone => onChange({ phone })} />
  <${Field} label="Email" type="email" value=${client.email} onChange=${email => onChange({ email })} />`;
/** What an invoice needs, for someone new who only pays. [booker] is who booked, when they are new as well. */
export const PayerBasics = ({ client, onChange, nameError, booker }) => html`<${NameField} client=${client} onChange=${onChange} error=${nameError} beside=${booker} />
  <${Field} label="Business name" capitals="words" value=${client.businessName} onChange=${businessName => onChange({ businessName })} help="The invoice is made out to this. Leave it empty for a person." />
  <${Field} label="ABN" value=${client.abn} onChange=${abn => onChange({ abn })} error=${abnProblem(client.abn)} />
  <${Field} label="Email" type="email" value=${client.email} onChange=${email => onChange({ email })} help="Invoices and receipts go here" />
  <${Field} label="Address" lines=${2} capitals="words" value=${client.address} onChange=${address => onChange({ address })} help="Printed on their invoices" />`;
export const NEW_CLIENT = { name: '', ...NO_DETAILS };
/** Finds a client, or starts a new one. [same] is a first choice that needs no client of its own, in place of [none]. */
export function ClientPicker({ onPick, onNew, onClose, students = [], none = 'No client', title = 'Choose a client', same = '' }) {
  const { data } = useHarpy(), [search, setSearch] = useState(''), typed = search.trim(), name = /\p{L}/u.test(typed) && !typed.includes('@') ? typed : '';
  return html`<${Dialog} title=${title} onClose=${onClose} buttons=${html`<${Button} kind="plain" onClick=${onClose}>Cancel<//>`}>
    <${SearchBox} hint="Name, phone or email" value=${search} onChange=${setSearch} autofocus />
    <div class="rows">
      ${!typed && same && html`<${Row} title=${same} onClick=${() => onPick(null)} />`}
      ${onNew && html`<${Row} icon="add" title=${name ? `Add “${name}” as a new client` : 'Add a new client'} onClick=${() => onNew(name)} />`}
      ${matching(data.clients, search, students).map(c => {
        const theirs = filled([worksFor(c), ...students.filter(s => s.clientId === c.id && s.name !== c.name).map(s => s.name)]).join(', ');
        return html`<${Row} key=${c.id} title=${c.name} detail=${theirs} onClick=${() => onPick(c)} />`;
      })}
      ${!typed && !same && none && html`<${Row} title=${none} onClick=${() => onPick(null)} />`}
    </div><//>`;
}

// Messages

/** Opens a message that is already written, for the harpist to change and send. Only a text says who it is from, because an email has a signature. [to] is for one that goes to another address than the client's own. */
export function MessageButtons({ client, to = client?.email, subject, message }) {
  const { data } = useHarpy(), copy = useCopy(), email = to?.trim(), phone = client?.phone.replace(/[^\d+]/g, '');
  return html`<div class="buttons-row">
    ${email && html`<${Button} icon="mail" href=${mailto(email, subject, message)}>Email<//>`}
    ${phone && html`<${Button} icon="sms" href=${`sms:${phone}?&body=${encodeURIComponent(`${message}\n\n${signOff(data)}`)}`}>Text<//>`}
    <${Button} icon="copy" onClick=${() => copy(message, 'Message copied')}>Copy<//>
  </div>`;
}
export const MessageDialog = ({ title, client, to, subject, message, onClose }) => html`<${Dialog} title=${title} onClose=${onClose} buttons=${html`<${Button} kind="plain" onClick=${onClose}>Close<//>`}>
  <p class="words-only">${message}</p><${MessageButtons} ...${{ client, to, subject, message }} /><//>`;
/** Messages about a booking that are there whenever one is wanted, already written. */
export function ReadyMessages({ booking }) {
  const { data, today, minute } = useHarpy(), [open, setOpen] = useState(null), messages = readyMessages(data, booking, today * 1440 + minute), chosen = messages.find(m => m.label === open);
  return html`${messages.map(m => html`<${Row} title=${m.label} detail=${m.detail} onClick=${() => setOpen(m.label)} />`)}
    ${chosen && html`<${MessageDialog} title=${chosen.label} client=${data.client(booking.clientId)} subject=${chosen.subject} message=${chosen.text} onClose=${() => setOpen(null)} />`}`;
}
/** A client who hasn't heard about a change, with the message to send them. */
export function TellPanel({ item, href }) {
  const { act } = useHarpy();
  return html`<${Panel}>
    ${href ? html`<a href=${href}><b>${tellTitle(item)}</b></a>` : html`<b>${tellTitle(item)}</b>`}<p class="quiet">${tellSummary(item)}</p>
    <${MessageButtons} client=${item.client} subject=${item.subject} message=${item.message} />
    <div class="buttons-row end"><${Button} kind="plain" onClick=${() => act(s => item.changes.forEach(c => s.remove('untold_changes', c.told.bookingId)))}>They know<//></div>
  <//>`;
}

// Rows

export const bookingString = b => (isActive(b) ? b.type.toLowerCase() : 'outline');
export function BookingRow({ booking: b, title, detail, short }) {
  const { data, today } = useHarpy();
  return html`<${Row} href=${`#/booking/${b.id}`} title=${title ?? data.titleOf(b)} detail=${detail ?? b.venue} trailing=${asRelativeDate(b.date, today)}
    under=${short || b.status === 'CONFIRMED' ? asTime(b.startMinute) : BOOKING_STATUSES[b.status]} tone=${!short && b.status === 'ENQUIRY' && 'warning'} string=${bookingString(b)} open=${b.status === 'ENQUIRY'} />`;
}
export const STATE_TONES = { PAID: 'good', ACCEPTED: 'good', OVERDUE: 'error', UNPAID: 'warning', PART_PAID: 'warning' };
export function InvoiceRow({ invoice, title, detail }) {
  const { data, today } = useHarpy(), s = summarise(data, invoice, today);
  return html`<${Row} href=${`#/invoice/${invoice.id}`} title=${title ?? invoice.number} detail=${detail ?? KINDS[invoice.kind]} trailing=${asMoney(s.totalCents)} under=${STATES[s.state]} tone=${STATE_TONES[s.state]} />`;
}
/** Starts a quote or an invoice, for a client or one of their bookings. */
export const BillingButtons = ({ clientId, bookingId }) => {
  const about = [bookingId && `booking=${bookingId}`, clientId && `client=${clientId}`].filter(Boolean).join('&');
  return html`<${QuickActions} actions=${[{ label: 'Add quote', icon: 'newInvoice', href: `#/invoice/new?quote=1&${about}` }, { label: 'Add invoice', icon: 'newExpense', href: `#/invoice/new?${about}` }]} />`;
};

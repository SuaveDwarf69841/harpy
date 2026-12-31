/*
 * A client can be a business, or work for one. Its name goes on whatever is made out to them, and in the
 * accountant's files. Everywhere else they go by their own name. The same as
 * feature/clients/ClientBusiness.kt on the phone, and what a client booked or pays for is in ClientRecords.kt.
 */
import { isPaidByAnother, payerOf } from '../data.js';
import { filled } from '../formats.js';
import { spacedAbn } from '../words.js';

const text = (client, column) => (client?.[column] ?? '').trim();
/** Who a quote, an invoice or a contract is made out to. */
export const madeOutTo = client => text(client, 'businessName') || text(client, 'name');
/** The words of a name with a space around each, so that Sam isn't found in Samson. */
const asWords = name => `${name.split(/[^\p{L}\p{N}'’]+/u).filter(Boolean).map(word => ` ${word.toLowerCase()}`).join('')} `;
/** The business they work for. Empty when its name has theirs in it, such as Harbour View for Harbour View Pty Ltd. */
export const worksFor = client => { const business = text(client, 'businessName'); return asWords(business).includes(asWords(text(client, 'name'))) ? '' : business; };
/** "Mia Hart, Perth Events", to tell clients apart when choosing one. */
export const nameAndBusiness = client => filled([client?.name, worksFor(client)]).join(', ');
export const hasBusinessDetails = client => ['businessName', 'abn', 'invoiceEmail', 'invoiceAddress'].some(column => text(client, column));
/** Where to send a quote or an invoice. A quote goes to whoever asked for it, and an invoice to whoever pays it. */
export const emailFor = (client, invoice) => (invoice.kind === 'INVOICE' && text(client, 'invoiceEmail')) || text(client, 'email');
/** "ABN 51 824 753 556", or nothing without one. */
export const abnLine = abn => (abn.trim() ? `ABN ${spacedAbn(abn)}` : '');
/** The client at the top of a paper. From $1,000, a tax invoice has to say who the buyer is, or give their ABN. */
export const addressLines = (client, forInvoice = false) => filled([
  madeOutTo(client), abnLine(text(client, 'abn')), worksFor(client) && `Attention: ${text(client, 'name')}`,
  (forInvoice && text(client, 'invoiceAddress')) || text(client, 'address'), (forInvoice && text(client, 'invoiceEmail')) || text(client, 'email'),
]);

/** What a client booked, and what somebody else booked that they get the invoice for. */
export const allBookingsOf = (data, clientId) => [...data.bookingsOf(clientId), ...data.bookingsBilledTo(clientId).filter(b => b.clientId !== clientId)];
/** "Booked by Perth Events" or "Invoice goes to Mia Hart", for a booking of theirs that has another client on it as well. */
export function otherClient(data, booking, clientId) {
  const booked = booking.clientId === clientId, other = isPaidByAnother(booking) && data.client(booked ? payerOf(booking) : booking.clientId)?.name.trim();
  return other ? `${booked ? 'Invoice goes to' : 'Booked by'} ${other}` : '';
}
/** A client on a booking, invoice or contract can’t be deleted, because those records need their name. Nor can one with students. */
export const canDeleteClient = (data, id) => !data.bookings.some(b => b.clientId === id || b.invoiceClientId === id) && !data.invoices.some(i => i.clientId === id) &&
  !data.contracts.some(c => c.clientId === id) && !data.studentsOf(id).length;

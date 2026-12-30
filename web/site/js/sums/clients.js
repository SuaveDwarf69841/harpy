/*
 * A client can be a business, or work for one. Its name goes on whatever is made out to them, and in the
 * accountant's files. Everywhere else they go by their own name. The same as
 * feature/clients/ClientBusiness.kt on the phone.
 */
import { filled } from '../formats.js';
import { spacedAbn } from '../words.js';

const text = (client, column) => (client?.[column] ?? '').trim();
/** Who a quote, an invoice or a contract is made out to. */
export const madeOutTo = client => text(client, 'businessName') || text(client, 'name');
/** The business they work for. Empty when their own name says it already, such as Harbour View for Harbour View Pty Ltd. */
export const worksFor = client => { const business = text(client, 'businessName'); return business.toLowerCase().includes(text(client, 'name').toLowerCase()) ? '' : business; };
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

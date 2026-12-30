/*
 * The words on a printed quote, invoice, receipt or contract, ready to be laid out by paper.js. The
 * same as feature/invoices/{InvoicePaper,Receipt}.kt and the end of Contracts.kt on the phone.
 */
import { asLongDate, asMoney, filled, gstIn, upper } from '../formats.js';
import { greeting, nameFor } from '../data.js';
import { TABLES } from '../schema.js';
import { CONTRACT_KINDS, KINDS, OTHER_METHOD } from '../words.js';
import { amountDue, creditLabel, documentNumber, savedInvoice, savedLines, summarise, totalOf } from './billing.js';
import { workFacts } from './calls.js';
import { abnLine, addressLines } from './clients.js';
import { bookingsUnder, clausesOf, signedText } from './contracts.js';
import { forWhat, occasionFor } from './wording.js';

const fact = (label, value, strong = false) => ({ label, value, strong });
const section = (heading, text) => ({ heading, text });

function paperBrand({ settings, branding }) {
  return {
    name: settings.businessName.trim(), tagline: branding.tagline.trim(),
    details: filled([abnLine(settings.abn), settings.address, settings.phone, settings.email]), style: branding.style, colour: branding.colour,
  };
}
const paper = (data, parts) => ({ number: '', facts: [], client: [], occasion: '', work: [], rows: [], totals: [], sections: [], signatures: [], receiptFor: '', brand: paperBrand(data), ...parts });
/** The number and dates at the top. */
export const numbered = p => [...(p.number.trim() ? [fact('Number', p.number)] : []), ...p.facts];
/** What to call it when it is saved as a PDF. */
export const paperName = p => filled([...(p.number.trim() ? [p.number] : [p.title, p.receiptFor.trim() || p.client[0]]), p.brand.name]).join(' ');
export const paperSubject = p => filled([p.title, p.number, p.receiptFor.trim() && `for ${p.receiptFor}`]).join(' ') + (p.brand.name ? ` from ${p.brand.name}` : '');

/** A draft is printed just before it is sent, so work out what is due as if it already was. */
const asSent = invoice => (invoice.status === 'DRAFT' ? { ...invoice, status: 'SENT' } : invoice);

/**
 * A tax invoice needs those words, the seller and ABN, the date, each item with its quantity and
 * price, and the GST; from $1,000 it names the buyer too. Without GST registration it must not be
 * called a tax invoice.
 */
export function invoicePaper(data, invoice) {
  const isQuote = invoice.kind === 'QUOTE', isVoid = invoice.status === 'VOID', summary = summarise(data, asSent(invoice), invoice.issueDate), payments = data.paymentsOf(invoice.id), due = summary.nextDue;
  const several = data.bookingsOn(invoice.id).length > 1, booking = data.booking(invoice.bookingId), pay = data.settings.paymentDetails.trim();
  return paper(data, {
    title: (isQuote ? 'Quote' : invoice.includesGst ? 'Tax invoice' : 'Invoice') + (isVoid ? ' (void)' : ''), number: invoice.number,
    facts: [fact('Date', asLongDate(invoice.issueDate)), isQuote ? fact('Valid until', asLongDate(invoice.dueDate)) : due && fact(due.isDeposit ? 'Balance due' : 'Due', asLongDate(invoice.dueDate))].filter(Boolean),
    client: addressLines(data.client(invoice.clientId), !isQuote), occasion: occasionFor(data, booking, invoice.clientId), work: workFacts(invoice).map(([label, value]) => fact(label, value)),
    rows: data.linesOf(invoice.id).map(l => ({ description: l.description, quantity: String(l.quantity), each: asMoney(l.unitCents), amount: asMoney(l.quantity * l.unitCents) })),
    totals: [
      fact('Total', asMoney(summary.totalCents), true), invoice.includesGst && fact('Includes GST of', asMoney(summary.gstCents)),
      ...payments.map(p => fact(creditLabel(data, p) ?? `${p.amountCents < 0 ? 'Refunded' : 'Paid'} ${asLongDate(p.date)}`, asMoney(p.amountCents))),
      payments.length > 0 && !isVoid && fact('Still to pay', asMoney(Math.max(0, summary.owingCents)), true),
    ].filter(Boolean),
    sections: [
      due?.isDeposit && section('When to pay', `Deposit of ${asMoney(due.cents)} by ${asLongDate(due.date)}\nBalance of ${asMoney(summary.owingCents - due.cents)} by ${asLongDate(invoice.dueDate)}`),
      isQuote && invoice.depositCents > 0 && section('Deposit', `${asMoney(invoice.depositCents)} to confirm the ${several ? 'bookings' : 'booking'}`),
      due && pay && section('How to pay', `${pay}\nReference: ${invoice.number}`),
      invoice.notes.trim() && section('Notes', invoice.notes.trim()),
      !invoice.includesGst && section('', 'No GST has been charged.'),
    ].filter(Boolean),
  });
}
/** The quote or invoice as it would be if the form was saved now, with the number it would get. */
export function formPaper(data, form) {
  const { settings } = data, saved = savedInvoice(form), id = saved.id ?? 'new';
  const invoice = { ...saved, id, number: saved.number || documentNumber(saved.kind, saved.kind === 'QUOTE' ? settings.nextQuoteNumber : settings.nextInvoiceNumber) };
  return invoicePaper(data.with({
    invoices: [...data.invoices.filter(i => i.id !== id), invoice],
    invoiceLines: [...data.invoiceLines.filter(l => l.invoiceId !== id), ...savedLines(form).map((l, position) => ({ ...l, id: `new ${position}`, invoiceId: id, position }))],
    invoiceBookings: [...data.invoiceBookings.filter(l => l.invoiceId !== id), ...form.covers.map(bookingId => ({ invoiceId: id, bookingId }))],
  }), invoice);
}

/** What the email with an invoice says until the harpist writes their own. */
export const INVOICE_EMAIL = 'Hi [name],\n\nHere is [invoice]. [what to pay]';
/** The words in brackets that Harpy fills in for each invoice. */
export const EMAIL_DETAILS = ['name', 'invoice', 'what to pay', 'invoice number', 'event', 'total'];
/** The harpist's own wording for the email with an invoice, or the wording Harpy starts with. */
export const invoiceEmail = data => (data.settings.invoiceEmail.trim() ? data.settings.invoiceEmail : INVOICE_EMAIL);
/** What to store. Harpy's own wording isn't stored, and neither is an empty message. */
export const invoiceEmailToSave = typed => (typed.trim() === INVOICE_EMAIL ? '' : typed.trim());
/** Why the wording can't be used, or nothing. A client would get the brackets just as they are. */
export function invoiceEmailProblem(wording) {
  const unknown = wording.match(/\[[^[\]]+\]/g)?.find(found => !EMAIL_DETAILS.includes(found.slice(1, -1).toLowerCase()));
  return unknown ? `Harpy can't fill in ${unknown}. Choose one from the list, or take the brackets off.` : '';
}
/** The wording with each part in brackets replaced by its value. One with nothing to say leaves no gap, and one that starts a sentence gets a capital. */
export function fillIn(wording, values) {
  let made = '', from = 0;
  for (const match of wording.matchAll(/\[[^[\]]+\]/g)) {
    made += wording.slice(from, match.index);
    from = match.index + match[0].length;
    const value = values[match[0].slice(1, -1).toLowerCase()] ?? match[0], before = made.replace(/ +$/, ''), starts = !before || before.endsWith('\n');
    if (value) { made += starts || /[.!?]$/.test(before) ? upper(value) : value; continue; }
    const rest = wording.slice(from).replace(/^ +/, '');
    if (starts && (!rest || rest.startsWith('\n'))) made = made.trimEnd();
    else if (starts) from = wording.length - rest.length;
    else made = before;
  }
  return (made + wording.slice(from)).trim();
}

/** What goes in the email with the PDF. The person can change it before sending. */
export function invoiceMessage(data, invoice, today) {
  const { totalCents, paidCents, nextDue: due } = summarise(data, asSent(invoice), today), about = forWhat(data, invoice), payments = data.paymentsOf(invoice.id), several = data.bookingsOn(invoice.id).length > 1, client = data.client(invoice.clientId);
  if (invoice.kind === 'QUOTE') {
    return `${greeting(client)}\n\nThank you for getting in touch. Here is my quote${about}, for ${asMoney(totalCents)}. It's valid until ${asLongDate(invoice.dueDate)}` +
      `${invoice.depositCents > 0 ? `, and a deposit of ${asMoney(invoice.depositCents)} holds the ${several ? 'dates' : 'date'}` : ''}. Please let me know if you'd like to go ahead, or if you have any questions.`;
  }
  const credits = payments.filter(p => p.creditInvoiceId !== null), credit = credits.reduce((n, p) => n + p.amountCents, 0);
  // Whatever else was paid came from another invoice, and saying thank you for it again would puzzle them.
  const toPay = !due ? paidCents <= 0 ? '' : credits.length === payments.length ? "Your credit covers it, so there's nothing to pay." : "It shows what you've paid, and there's nothing left to pay. Thank you."
    : due.isDeposit ? `A deposit of ${asMoney(due.cents)} is due by ${asLongDate(due.date)}, and the balance by ${asLongDate(invoice.dueDate)}.`
      : `${asMoney(due.cents)} is due by ${asLongDate(due.date)}${credit > 0 ? `, after your credit of ${asMoney(credit)}` : ''}.`;
  return fillIn(invoiceEmail(data), {
    name: nameFor(client), invoice: `invoice ${invoice.number}${about}`, 'what to pay': toPay, 'invoice number': invoice.number, event: about.replace(/^ for /, '') || 'harp music', total: asMoney(totalCents),
  });
}
/** An invoice to try the wording on: the newest one, or a made-up one before there are any. */
export function invoiceEmailExample(data, wording, today) {
  const settings = { ...data.settings, invoiceEmail: wording }, real = data.invoices.filter(i => i.kind === 'INVOICE' && i.status !== 'VOID').reduce((last, i) => (!last || i.issueDate >= last.issueDate ? i : last), null);
  if (real) return { title: `With ${real.number} it says`, message: invoiceMessage(data.with({ settings }), real, today) };
  const start = (table, row) => ({ ...TABLES[table].columns, id: 'example', ...row });
  const invoice = start('invoices', { kind: 'INVOICE', status: 'DRAFT', number: 'INV-0024', clientId: 'example', bookingId: 'example', issueDate: today, dueDate: today + settings.paymentTermDays });
  const made = data.with({
    settings, clients: [start('clients', { name: 'Alex Example', greetingName: 'Alex' })], bookings: [start('bookings', { type: 'WEDDING', status: 'CONFIRMED', clientId: 'example', date: today + 40 })],
    invoices: [invoice], invoiceLines: [start('invoice_lines', { invoiceId: 'example', quantity: 1, unitCents: 119_000 })],
  });
  return { title: 'It could say', message: invoiceMessage(made, invoice, today) };
}

/** What had been paid once this payment was in, so that a receipt still says the same after later payments. */
const paidBy = (data, payment) => { const all = data.paymentsOf(payment.invoiceId); return all.slice(0, all.findIndex(p => p.id === payment.id) + 1); };
/** What was left to pay after a payment: the next of it, and the balance after that when the next is only the rest of a deposit. Nothing for a refund, or on a void invoice, which asks for nothing more. */
function leftAfter(data, payment) {
  const invoice = data.invoice(payment.invoiceId);
  if (payment.amountCents < 0 || invoice.status === 'VOID') return null;
  const total = totalOf(data.linesOf(invoice.id)), paid = paidBy(data, payment).reduce((n, p) => n + p.amountCents, 0), next = amountDue(invoice, total, paid, payment.date);
  return next && { ...next, balance: total - paid - next.cents };
}
/** A receipt is for one payment, or one refund. */
export function receiptPaper(data, payment) {
  const invoice = data.invoice(payment.invoiceId), refund = payment.amountCents < 0, isVoid = invoice.status === 'VOID', left = leftAfter(data, payment), total = totalOf(data.linesOf(invoice.id)), method = payment.method.trim();
  const label = p => creditLabel(data, p) ?? `${p.amountCents < 0 ? 'Refunded' : 'Paid'} ${asLongDate(p.date)}`;
  return {
    // The invoice has the words, the client and the items. A receipt only says something else about the money.
    ...invoicePaper(data, invoice), title: refund ? 'Refund receipt' : 'Receipt', number: '', receiptFor: invoice.number,
    // Those were for planning the day, and a receipt is about the money.
    work: [],
    facts: [fact('Date', asLongDate(payment.date)), method && method !== OTHER_METHOD && fact(refund ? 'Refunded by' : 'Paid by', method), fact(KINDS.INVOICE, invoice.number + (isVoid ? ' (void)' : ''))].filter(Boolean),
    totals: [
      fact('Total', asMoney(total)), invoice.includesGst && fact('Includes GST of', asMoney(gstIn(total))), ...paidBy(data, payment).slice(0, -1).map(p => fact(label(p), asMoney(p.amountCents))),
      fact(label(payment), asMoney(payment.amountCents), true), !refund && !isVoid && fact('Still to pay', asMoney(left ? left.cents + left.balance : 0)),
    ].filter(Boolean),
    sections: [
      left ? section('What\'s left to pay', left.isDeposit
        ? `${asMoney(left.cents)} of the deposit by ${asLongDate(left.date)}\nBalance of ${asMoney(left.balance)} by ${asLongDate(invoice.dueDate)}` : `${asMoney(left.cents)} by ${asLongDate(left.date)}`) : !refund && !isVoid && section('Paid in full', 'Thank you.'),
      section('', invoice.includesGst ? `Your tax invoice is ${invoice.number}, dated ${asLongDate(invoice.issueDate)}.` : 'No GST has been charged.'),
    ].filter(Boolean),
  };
}
export function receiptMessage(data, payment) {
  const invoice = data.invoice(payment.invoiceId), amount = asMoney(Math.abs(payment.amountCents)), about = forWhat(data, invoice), left = leftAfter(data, payment);
  const body = payment.amountCents < 0 ? `I've refunded ${amount}${about}. The receipt is attached.`
    : left ? `Thank you for your payment of ${amount}${about}. Your receipt is attached. The ${asMoney(left.cents)} left ${left.isDeposit ? 'of the deposit' : 'to pay'} ` +
      `${left.date < payment.date ? 'was' : 'is'} due by ${asLongDate(left.date)}${left.isDeposit ? `, and the balance of ${asMoney(left.balance)} is due by ${asLongDate(invoice.dueDate)}` : ''}.`
      : invoice.status === 'VOID' ? `Your receipt for ${amount}${about} is attached.` : `Thank you for your payment of ${amount}${about}. Your receipt is attached, and everything is now paid.`;
  return `${greeting(data.client(invoice.clientId))}\n\n${body}`;
}

/** A signature is kept as the strokes that were drawn, on a pad 1000 wide and 400 high: "x,y x,y|x,y". */
export const strokesOf = text => text.split('|').map(s => s.split(' ').map(d => /^(-?\d+),(-?\d+)$/.exec(d)).filter(Boolean).map(d => [Number(d[1]), Number(d[2])])).filter(s => s.length);
export const encodeStrokes = strokes => strokes.map(s => s.map(dot => dot.join(',')).join(' ')).join('|');
export function contractPaper(data, contract) {
  const client = data.client(contract.clientId), signed = contract.status !== 'DRAFT' && contract.signedDate !== null, under = bookingsUnder(data, contract);
  const date = signed ? signedText(contract).replace(', ', '\n') : 'Date:';
  return paper(data, {
    title: CONTRACT_KINDS[contract.kind] + (contract.status === 'CANCELLED' ? ' (cancelled)' : ''), facts: [fact('Date', asLongDate(contract.date))], client: addressLines(client),
    // The first part of the agreement gives the dates when there are several.
    occasion: under.length === 1 ? occasionFor(data, under[0], contract.clientId) : '', sections: clausesOf(contract.clauses).map((c, i) => section(`${i + 1}. ${c.heading}`.trim(), c.text)),
    signatures: [
      { role: 'Client', name: contract.signerName.trim() || (signed ? client?.name ?? '' : ''), strokes: strokesOf(contract.signature), note: date },
      { role: 'Harpist', name: contract.harpistName, strokes: strokesOf(contract.harpistSignature), note: !contract.harpistSignature && !signed ? 'Date:' : date },
    ],
  });
}
/** A made-up invoice carrying the real business details, to try a look on. */
export function samplePaper(data, branding, today) {
  const { settings } = data, brand = paperBrand({ settings, branding });
  return paper(data, {
    title: settings.gstRegistered ? 'Tax invoice' : 'Invoice', number: 'INV-0024', brand: { ...brand, name: brand.name || 'Your business name', details: brand.details.length ? brand.details : ['Your ABN, phone and email'] },
    facts: [fact('Date', asLongDate(today)), fact('Due', asLongDate(today + settings.paymentTermDays))], client: ['Alex Example', 'alex@example.com'], occasion: `Wedding on ${asLongDate(today + 40)}`,
    rows: [{ description: 'Ceremony and drinks\nUp to 3 hours', quantity: '1', each: '$1,100.00', amount: '$1,100.00' }, { description: 'Travel, 60 km', quantity: '1', each: '$90.00', amount: '$90.00' }],
    totals: [fact('Total', '$1,190.00', true), settings.gstRegistered && fact('Includes GST of', '$108.18')].filter(Boolean), sections: [section('How to pay', settings.paymentDetails.trim() || 'Your bank details')],
  });
}

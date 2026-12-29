/*
 * Money that was taken out before a payment reached the harpist: an agency's commission, or the fee on a card
 * payment. The whole payment is income and what was kept is an expense, which is how both go on a tax return.
 * The same as feature/invoices/KeptFees.kt on the phone.
 */
import { asMoney } from '../formats.js';
import { abnOf } from './expenses.js';

export const KEPT = { COMMISSION: 'Commission', FEE: 'Card or app fee' };
const KEPT_CATEGORIES = { COMMISSION: 'MUSICIANS', FEE: 'ADMIN' };

/** How much is missing from a payment of [cents], when little enough of it is for someone to have kept the rest. */
export function missingFrom(summary, cents) {
  if (!summary.nextDue) return 0;
  const due = summary.nextDue.cents, rest = cents <= due ? due - cents : summary.owingCents - cents;
  return rest > 0 && rest <= cents ? rest : 0;
}
/** Names the payment by its amount too, so that two on one day can be told apart. */
const noteFor = (cents, number) => `Kept from the payment of ${asMoney(cents)} for ${number}`;
const firstLine = text => text.split('\n')[0].trim();
/** Whether [notes] are on what was kept from a payment of [cents] towards invoice [number]. Harpy 1.19 left the amount out. */
export const isKeptFrom = (notes, cents, number) => [noteFor(cents, number), `Kept from the payment for ${number}`].includes(firstLine(notes));
/** These notes once the payment is for [cents] or the invoice is [number]. What the harpist wrote underneath stays. */
export const keptAs = (notes, cents, number) => [noteFor(cents, number), notes.split('\n').slice(1).join('\n')].filter(Boolean).join('\n');
/** The expense that goes with [payment] when [by] kept [cents] of it. GST on it needs their tax invoice, so it is left for the harpist to add. */
export const keptExpense = (data, payment, cents, kind, by) => ({
  date: payment.date, supplier: by.trim(), category: KEPT_CATEGORIES[kind], amountCents: cents, gstCents: 0, businessPercent: 100, receiptFile: null,
  notes: noteFor(payment.amountCents, data.invoice(payment.invoiceId).number), supplierAbn: abnOf(data, by), otherCategory: '',
});
/** What was kept from [payment]. An expense with another date, or with that note taken off, stands on its own. */
export function keptFrom(data, payment) {
  if (payment.amountCents <= 0 || payment.creditInvoiceId !== null) return [];
  const that = data.expensesOn(payment.date).filter(e => e.notes.startsWith('Kept')), invoice = data.invoice(payment.invoiceId);
  if (!that.length || !invoice) return [];
  const sameDay = data.paymentsOf(payment.invoiceId).filter(p => p.date === payment.date && p.amountCents > 0 && p.creditInvoiceId === null);
  // Two payments on one day can't both have it.
  return that.filter(e => sameDay.findLast(p => isKeptFrom(e.notes, p.amountCents, invoice.number))?.id === payment.id);
}
/** "$150.00 kept by Willow Events", or nothing when all of it arrived. */
export const keptText = (data, payment) => keptFrom(data, payment).map(e => `${asMoney(e.amountCents)} kept${e.supplier.trim() ? ` by ${e.supplier.trim()}` : ''}`).join(', ');

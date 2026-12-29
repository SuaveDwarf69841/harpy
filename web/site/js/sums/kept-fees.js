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
const noteFor = invoice => `Kept from the payment for ${invoice.number}`;
/** The expense that goes with [payment] when [by] kept [cents] of it. GST on it needs their tax invoice, so it is left for the harpist to add. */
export const keptExpense = (data, payment, cents, kind, by) => ({
  date: payment.date, supplier: by.trim(), category: KEPT_CATEGORIES[kind], amountCents: cents, gstCents: 0, businessPercent: 100, receiptFile: null,
  notes: noteFor(data.invoice(payment.invoiceId)), supplierAbn: abnOf(data, by), otherCategory: '',
});
/** What was kept from [payment]. An expense with another date, or with that note taken off, stands on its own. */
export function keptFrom(data, payment) {
  if (payment.amountCents <= 0 || payment.creditInvoiceId !== null) return [];
  const that = data.expensesOn(payment.date).filter(e => e.notes.startsWith('Kept'));
  // Two payments on one day can't both have it.
  if (!that.length || data.paymentsOf(payment.invoiceId).filter(p => p.date === payment.date && p.amountCents > 0).at(-1).id !== payment.id) return [];
  const invoice = data.invoice(payment.invoiceId);
  return invoice ? that.filter(e => e.notes.split('\n')[0].trim() === noteFor(invoice)) : [];
}
/** "$150.00 kept by Willow Events", or nothing when all of it arrived. */
export const keptText = (data, payment) => keptFrom(data, payment).map(e => `${asMoney(e.amountCents)} kept${e.supplier.trim() ? ` by ${e.supplier.trim()}` : ''}`).join(', ');

/* Recording money that came in for an invoice or went back, and what to do with any that is over. */
import { Button, Chips, Confirm, DateField, Field, FormDialog, MoneyField, OtherField, Panel, Quiet, Row, Switch, html, useFilledIn, useHarpy, useState } from '../ui.js';
import { asMoney, asShortDate, yearLabel, yearOf } from '../formats.js';
import { OTHER_METHOD, PAYMENT_METHODS, otherMethod, pastPaymentMethods } from '../words.js';
import { creditOn, creditToMove, creditsToUse, isOwedCredit, placesForCredit } from '../sums/billing.js';
import { KEPT, keptExpense, keptFrom, keptText, missingFrom } from '../sums/kept-fees.js';
import { isLockedDay } from '../sums/tax.js';
import { deletePayment, savePayment, useCredit } from '../actions.js';

/** [payment] is one being changed. A refund is kept as a payment below zero, and typed as a plain amount. */
export function PaymentDialog({ summary, payment = null, refund = false, onSaved, onDeleted, onClose }) {
  const { data, today, act, remove } = useHarpy(), { invoice } = summary, [tried, setTried] = useState(false);
  // Money on a void invoice may be a deposit the harpist is keeping, so its refund is left for them to fill in.
  const suggested = refund ? (invoice.status !== 'VOID' ? creditOn(data, invoice) : 0) : summary.nextDue?.cents ?? 0;
  const [{ cents, date, method, other, kept, keptBy }, edit] = useFilledIn(() => {
    const paid = payment?.method ?? PAYMENT_METHODS[0], listed = PAYMENT_METHODS.includes(paid);
    return { cents: payment ? Math.abs(payment.amountCents) : suggested, date: payment?.date ?? today, method: listed ? paid : OTHER_METHOD, other: listed || paid === OTHER_METHOD ? '' : paid, kept: '', keptBy: '' };
  }, payment);
  // What an agency or a card reader took out before the rest arrived.
  const missing = payment || refund ? 0 : missingFrom(summary, cents), payer = data.client(invoice.clientId)?.name.trim() ?? '', gone = payment ? keptText(data, payment) : '';
  // Whoever pays by card isn't the one who keeps the fee.
  const usual = kind => (kind === 'COMMISSION' ? payer : ''), pickKept = kind => edit({ kept: kind, keptBy: !kept || keptBy === usual(kept) ? usual(kind) : keptBy });
  const received = summary.paidCents - (payment?.amountCents ?? 0), owing = summary.totalCents - received, noun = refund ? 'refund' : 'payment';
  const error = cents <= 0 ? 'Enter the amount' : refund && cents > received ? `You’ve only received ${asMoney(received)}` : '', locked = isLockedDay(data, date) && `${yearLabel(yearOf(date))} is locked. Unlock it on the Tax tab first, under Year-end checklist.`;
  const save = async () => {
    setTried(true);
    if (error || locked) return;
    const fee = missing > 0 && kept, whole = fee ? cents + missing : cents;
    const saved = { ...payment, invoiceId: invoice.id, date, amountCents: refund ? -whole : whole, method: method === OTHER_METHOD ? otherMethod(other) : method, creditInvoiceId: null };
    const { done, result } = await act(s => savePayment(s, saved, fee ? [keptExpense(data, saved, missing, kept, keptBy)] : payment ? keptFrom(data, payment) : []));
    if (done) { onClose(); onSaved?.(result); }
  };
  return html`<${FormDialog} title=${`${payment ? 'Edit' : 'Record a'} ${noun}`} onSave=${save} onClose=${onClose} onDelete=${payment && (async () => { onClose(); await remove(`${refund ? 'Refund' : 'Payment'} of ${asMoney(Math.abs(payment.amountCents))} for ${invoice.number}`, s => deletePayment(s, data, payment), onDeleted); })}>
    <${MoneyField} label="Amount" cents=${cents} onChange=${c => edit({ cents: c })} error=${tried && error} help=${!refund && invoice.status === 'SENT' && cents > owing && `That’s ${asMoney(cents - Math.max(0, owing))} more than they owe`} />
    ${missing > 0 && html`<${Switch} label=${`Someone kept the other ${asMoney(missing)}`} help="Such as an agency’s commission or a card fee" on=${Boolean(kept)} onChange=${on => (on ? pickKept('COMMISSION') : edit({ kept: '', keptBy: '' }))} />
      ${kept && html`<${Chips} label="What it was" value=${kept} choices=${KEPT} onChange=${pickKept} />
        <${Field} label="Who kept it" value=${keptBy} onChange=${by => edit({ keptBy: by })} />
        <${Quiet}>Harpy records ${asMoney(cents + missing)} as paid, and ${asMoney(missing)} as an expense.${data.settings.gstRegistered > 0 && ' If they charged you GST, add it to the expense from their tax invoice.'}<//>`}`}
    ${gone && html`<${Quiet}>${gone}. It’s in your expenses, and goes from there if you delete this payment.<//>`}
    <${DateField} label=${refund ? 'Date refunded' : 'Date received'} day=${date} onChange=${d => edit({ date: d })} />
    ${locked && html`<p class="error" role="alert">${locked}</p>`}${date > today && html`<${Quiet}>This date hasn’t happened yet.<//>`}
    <${Chips} label="How" value=${method} choices=${[...PAYMENT_METHODS, OTHER_METHOD].map(m => [m, m])} onChange=${m => edit({ method: m })} />
    ${method === OTHER_METHOD && html`<${OtherField} label=${refund ? 'How you paid it back' : 'How they paid'} value=${other} onChange=${o => edit({ other: o })} past=${pastPaymentMethods(data)} example="PayPal or a cheque" />`}<//>`;
}

/** On an invoice with something to pay, the client's credit. On one that was paid too much, where that could go. */
export function CreditOffers({ invoice }) {
  const { data, today, act } = useHarpy(), [moving, setMoving] = useState(null), spare = creditOn(data, invoice), places = placesForCredit(data, invoice), owed = invoice.status !== 'VOID';
  const Offer = ({ title, detail, children }) => html`<${Panel}><b>${title}</b><p>${detail}</p>${children && html`<div class="buttons-row end">${children}</div>`}<//>`;
  const [from, to] = moving ?? [], cents = moving ? creditToMove(data, from, to) : 0;
  return html`${creditsToUse(data, invoice).map(c => html`<${Offer} title=${`${asMoney(c.cents)} ${isOwedCredit(c) ? 'in credit from' : 'was paid on'} ${c.from.number}`}
      detail=${isOwedCredit(c) ? 'They paid that much too much. You can put it towards this invoice.' : 'That invoice is void. If you aren’t keeping the money, you can put it towards this one.'}><${Button} kind="plain" onClick=${() => setMoving([c.from, invoice])}>Use it here<//><//>`)}
    ${spare > 0 && (owed || places.length > 0) && html`<${Offer} title=${owed ? `${asMoney(spare)} in credit` : `They paid ${asMoney(spare)} on this`}
      detail=${!places.length ? 'Harpy offers it on their next invoice. If you give it back instead, record a refund.' : owed ? 'You can put it towards another invoice, or give it back and record a refund.' : 'If you aren’t keeping it, you can put it towards another invoice, or give it back and record a refund.'}>
      ${places.length > 0 && places.map(p => html`<${Button} kind="plain" onClick=${() => setMoving([invoice, p])}>Put it towards ${p.number}<//>`)}<//>`}
    ${cents > 0 && html`<${Confirm} title=${`Put ${asMoney(cents)} towards ${to.number}?`} yes="Use the credit" onClose=${() => setMoving(null)} onYes=${() => { setMoving(null); act(s => useCredit(s, data, from, to, today)); }}>
      ${`It moves from ${from.number}, and isn’t counted as income again.${to.status === 'SENT' ? ` You’ve already sent ${to.number}, so send it again to show the new amount.` : ''}`}<//>`}`;
}
/** Credit isn't edited, because it is on two invoices at once. It can go back, and be moved again. */
export function CreditDialog({ payment, onClose }) {
  const { data, today, remove } = useHarpy(), here = data.invoice(payment.invoiceId)?.number ?? '', other = data.invoice(payment.creditInvoiceId)?.number ?? '', [from, to] = payment.amountCents > 0 ? [other, here] : [here, other], amount = asMoney(Math.abs(payment.amountCents));
  return html`<${Confirm} title=${`${amount} of credit`} yes="Put it back" no="Keep it" onClose=${onClose} onYes=${() => { onClose(); remove(`Credit of ${amount} from ${from} to ${to}`, s => deletePayment(s, data, payment)); }}>
    ${`It went from ${from} to ${to} on ${asShortDate(payment.date, today)}. You can put it back on ${from}.`}<//>`;
}
/** What a client has in credit, on their own screen. */
export const CreditRow = ({ credit: { from, cents }, owed }) => html`<${Row} title=${`${asMoney(cents)} ${owed ? 'in credit' : 'paid on a void invoice'}`}
  detail=${owed ? `From ${from.number}. Harpy offers it on their next invoice.` : `${from.number}. Harpy offers it on their next invoice, in case you aren’t keeping it.`} href=${`#/invoice/${from.id}`} />`;

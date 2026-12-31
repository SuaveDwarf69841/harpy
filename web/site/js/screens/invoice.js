/* One quote or invoice: what it says, sending it, its payments, and the form for it. */
import { Button, Chips, Choice, Confirm, DateField, Dialog, Fact, Field, FirstFew, FormDialog, IconButton, KmField, Labelled, Menu, MoneyField, NumberIn, OtherField, Pair, Panel, QuickActions, Quiet, Row, Rows, Screen, SectionTitle, Switch, TimeField, html, useDraft, useHarpy, useRef, useState } from '../ui.js';
import { contactOf, payerOf } from '../data.js';
import { asMoney, asSentence, asShortDate, asTime, distinct, filled, gstIn, sorted, sum } from '../formats.js';
import { BOOKING_STATUSES, INCOME_TYPES, methodInSentence, pastCalls } from '../words.js';
import { DEPOSIT_PERCENTS, STATES, addInstead, addLine, addPackage, alsoLastTime, billable, bookingsToChoose, byTerm, creditLabel, creditsFor, editInvoice, editLine, firstLine, formTotal, goesToAnother, invoiceFormFor, invoiceMadeFrom, invoiceProblems, isOwedCredit, lineName, missingDetails, newInvoiceForm, newLine, nextText, numberProblem, payerFor, paysFor, quotable, reminderMessage, repeatOf, summarise, toBillNow, travelCents, travelLine, waitingToBill, withBooking, withBookings, withClient, withDeposit, withDepositShare, withIssueDate, withoutLine } from '../sums/billing.js';
import { likelyCall, likelySoundCheck, nextSet, setsOf, storedSets } from '../sums/calls.js';
import { emailFor, nameAndBusiness, worksFor } from '../sums/clients.js';
import { contractFor } from '../sums/contracts.js';
import { EMAIL_DETAILS, INVOICE_EMAIL, formPaper, invoiceEmail, invoiceEmailExample, invoiceEmailProblem, invoiceEmailToSave, invoiceMessage, invoicePaper, receiptMessage, receiptPaper } from '../sums/documents.js';
import { keptText } from '../sums/kept-fees.js';
import { bookingCount, drivenKmTenths, isActive, startOf } from '../sums/planning.js';
import { setAsideFrom } from '../sums/tax.js';
import { asDates } from '../sums/wording.js';
import { acceptQuote, deleteInvoice, saveDocument, saveInvoice, trimmedClient } from '../actions.js';
import { Missing } from './missing.js';
import { CreditDialog, CreditOffers, PaymentDialog } from './payment.js';
import { PaperScreen, Pages, SendDialog, printPaper, useLogo } from './paper-view.js';
import { ClientBasics, ClientPicker, DELETED_NOTE, MessageDialog, NEW_CLIENT, STATE_TONES, bookingString } from './parts.js';

const nounOf = invoice => (invoice.kind === 'QUOTE' ? 'quote' : 'invoice');
/** The email, the PDF and the question of whether it went. */
function SendInvoice({ invoice, onClose }) {
  const { data, today, act } = useHarpy(), draft = invoice.status === 'DRAFT';
  return html`<${SendDialog} paper=${invoicePaper(data, invoice)} client=${data.client(invoice.clientId)} to=${emailFor(data.client(invoice.clientId), invoice)} message=${invoiceMessage(data, invoice, today)} onClose=${onClose}
    sent=${draft && (() => { onClose(); act(s => s.put('invoices', { id: invoice.id, status: 'SENT' })); })} note=${invoice.kind === 'QUOTE' ? 'Harpy will track this quote until it’s accepted or it ends.' : 'Harpy will track this invoice until it’s paid.'}>
    ${invoice.kind === 'INVOICE' && html`<div><${Button} kind="plain" href="#/invoice-email">Change the wording for every invoice<//></div>`}<//>`;
}
/** What the harpist gets for each part in brackets. */
const EMAIL_HELP = {
  name: 'What you call them', invoice: 'Its number and what it’s for', 'what to pay': 'How much is due and when, a deposit, or that it’s paid', 'invoice number': 'Only the number', event: 'What they booked, when and where', total: 'The whole amount',
};
/** The harpist's own wording for the email that goes with every invoice. */
export function InvoiceEmail() {
  const { data, today, finish } = useHarpy(), [{ wording }, edit] = useDraft(() => ({ wording: invoiceEmail(data) })), [tried, setTried] = useState(false), form = useRef(), problem = invoiceEmailProblem(wording), example = invoiceEmailExample(data, wording, today);
  const save = () => { setTried(true); if (!problem) finish(s => s.put('settings', { id: 1, invoiceEmail: invoiceEmailToSave(wording) }), null, 'settings'); };
  /** Where the cursor was, with a space on each side where it needs one. */
  const add = detail => {
    const area = form.current.querySelector('textarea'), before = wording.slice(0, area.selectionStart), after = wording.slice(area.selectionEnd), put = `${!before || /\s$/.test(before) ? '' : ' '}[${detail}]${/^[\p{L}\d]/u.test(after) ? ' ' : ''}`;
    edit({ wording: before + put + after });
    requestAnimationFrame(() => { area.focus(); area.selectionStart = area.selectionEnd = before.length + put.length; });
  };
  return html`<${Screen} title="Invoice email" back="settings" save=${{ label: 'Save', run: save, problem: tried && problem }}>
    <p>This goes with every invoice you email. You can still change each one before you send it.</p>
    <div ref=${form}><${Field} label="Message" lines=${7} value=${wording} onChange=${text => edit({ wording: text })} /></div>
    ${invoiceEmailToSave(wording) && html`<div><${Button} kind="plain" onClick=${() => edit({ wording: INVOICE_EMAIL })}>Go back to Harpy’s wording<//></div>`}
    <div class="tags"><small>Words in [brackets] are filled in for each invoice. Choose one to add it where you’re typing.</small><div class="chips">${EMAIL_DETAILS.map(d => html`<button type="button" class="chip" onClick=${() => add(d)}>${d}</button>`)}</div></div>
    <${SectionTitle}>${example.title}<//><p class="words-only letter">${example.message}</p>
    <${SectionTitle}>What each one says<//><${Panel}>${EMAIL_DETAILS.map(d => html`<${Labelled} label=${`[${d}]`}>${EMAIL_HELP[d]}<//>`)}<//><//>`;
}

export function Invoice({ id }) {
  const { data, today, act, go, remove } = useHarpy(), [asking, setAsking] = useState(''), [credit, setCredit] = useState(null), logo = useLogo(data.branding.logoFile), invoice = data.invoice(id);
  if (!invoice) return html`<${Missing} />`;
  const summary = summarise(data, invoice, today), isQuote = invoice.kind === 'QUOTE', { status } = invoice, isDraft = status === 'DRAFT', noun = nounOf(invoice), covered = data.bookingsOn(id), about = data.bookingsFor(invoice), payments = data.paymentsOf(id), client = data.client(invoice.clientId), made = isQuote && invoiceMadeFrom(data, invoice), from = data.invoice(invoice.quoteId);
  const setStatus = to => act(s => s.put('invoices', { id, status: to })), close = () => setAsking(''), missing = missingDetails(data.settings, invoice), last = payments.filter(p => p.creditInvoiceId === null).at(-1), share = last && setAsideFrom(data, last, today);
  const copy = async () => { const { done, result } = await act(s => saveDocument(s, data, repeatOf(data, invoice, today), covered.map(b => b.id))); if (done) go(`invoice/${result}`); };
  const open = about.find(b => isActive(b) && (b.type !== 'LESSON' || !covered.length)), main = isDraft ? { label: 'Send', run: () => setAsking('SEND') }
    : isQuote && (status === 'SENT' || (status === 'ACCEPTED' && !made)) ? { label: status === 'SENT' ? 'Accepted: make the invoice' : 'Make the invoice', run: () => setAsking('ACCEPT') } : summary.nextDue && { label: 'Record a payment', run: () => setAsking('PAY') };
  const next = summary.nextDue ? nextText(summary, today) : isQuote && status === 'SENT' ? `${invoice.dueDate < today ? 'Ended' : 'Open until'} ${asShortDate(invoice.dueDate, today)}` : summary.owingCents < 0 && status === 'SENT' ? `Paid ${asMoney(-summary.owingCents)} too much` : '';
  const going = about.filter(isActive).length, payer = isQuote && payerFor(data, invoice);
  return html`<${Screen} title=${invoice.number} back="money" wide save=${main || undefined} actions=${html`${(isDraft || status === 'SENT') && html`<${Button} icon="edit" href=${`#/invoice/${id}/edit`}>Edit<//>`}<${Menu} items=${[
    status === 'SENT' && !payments.length && { label: 'Mark as not sent', run: () => setStatus('DRAFT') },
    status === 'DECLINED' && { label: 'Reopen quote', run: () => setStatus('SENT') },
    // The dates on it have been charged for, so the next one starts from what hasn't.
    covered.length && !isQuote ? { label: 'Invoice them again', run: () => go(`invoice/new?client=${invoice.clientId}&toBill=1`) } : { label: 'Make a copy', run: copy },
    open && !contractFor(data, open.id) && status !== 'VOID' && { label: 'Write a contract', run: () => go(`contract/new?booking=${open.id}&client=${invoice.clientId}`) },
    summary.paidCents > 0 && { label: 'Record a refund', run: () => setAsking('REFUND') },
    !isQuote && status === 'SENT' && { label: 'Void invoice', run: () => setAsking('VOID') },
    status === 'VOID' && { label: 'Restore invoice', run: () => setStatus('SENT') },
    (isQuote || isDraft) && { label: `Delete ${noun}`, danger: true, run: () => setAsking('DELETE') },
  ]} />`}>
    <div class="columns"><div>
      <div><b class=${STATE_TONES[summary.state] ?? 'quiet'}>${STATES[summary.state]}</b><p class="amount">${asMoney(summary.totalCents)}</p>${next && html`<p>${next}</p>`}
        ${summary.paidCents > 0 && summary.owingCents > 0 && status === 'SENT' && html`<progress max=${summary.totalCents} value=${summary.paidCents}></progress><${Quiet}>${asMoney(summary.paidCents)} of ${asMoney(summary.totalCents)} paid<//>`}</div>
      <${Rows}>${isDraft && missing.length > 0 && html`<${Row} title="Before you send this" detail=${`Add your ${asSentence(missing)} in Settings.`} string="warning" href="#/settings" />`}
        ${summary.nextDue && data.booking(invoice.bookingId)?.status === 'CANCELLED' && html`<${Row} title="This still counts as owed to you" detail="The booking was cancelled. Void the invoice if they no longer have to pay it." string="warning" onClick=${() => setAsking('VOID')} />`}<//>
      <${QuickActions} actions=${[
    { label: 'Save or print', icon: 'print', run: () => printPaper(invoicePaper(data, invoice), logo) },
    isDraft ? { label: 'Mark as sent', icon: 'check', run: () => setStatus('SENT') } : { label: 'Send', icon: 'send', run: () => setAsking('SEND') },
    summary.nextDue && { label: 'Remind', icon: 'clock', run: () => setAsking('REMIND') },
    isQuote && status === 'SENT' && { label: 'Declined', icon: 'close', run: () => setStatus('DECLINED') },
    last && { label: 'Receipt', icon: 'newExpense', href: `#/receipt/${last.id}` },
  ].filter(Boolean)} />
      <${CreditOffers} invoice=${invoice} />
      <${Rows}>${made && html`<${Row} title=${`Invoice ${made.number}`} detail="Made from this quote" href=${`#/invoice/${made.id}`} />`}${from && html`<${Row} title=${`Quote ${from.number}`} detail="This invoice was made from it" href=${`#/invoice/${from.id}`} />`}
        ${client && html`<${Row} icon="people" title=${client.name} detail=${filled([worksFor(client), client.phone, emailFor(client, invoice)]).join('\n')} href=${`#/client/${client.id}`} />`}<//>
      ${data.booking(invoice.bookingId) && html`<${Rows}><${Covered} booking=${data.booking(invoice.bookingId)} /><//>`}
      <${FirstFew} items=${covered} more=${`Show all ${covered.length}`}>${b => html`<${Covered} key=${b.id} booking=${b} />`}<//>
      ${!isQuote && (payments.length > 0 || status === 'SENT') && html`<${SectionTitle}>Payments<//>${!payments.length && html`<${Quiet}>Nothing received yet.<//>`}
        <${Rows}>${payments.map(p => html`<${Row} key=${p.id} title=${asShortDate(p.date, today)} detail=${creditLabel(data, p) ?? (p.amountCents < 0 ? `Refund, ${methodInSentence(p.method)}` : filled([p.method, keptText(data, p)]).join(', '))} trailing=${asMoney(p.amountCents)} under=${p.creditInvoiceId === null && 'Receipt'}
          href=${p.creditInvoiceId === null ? `#/receipt/${p.id}` : undefined} onClick=${() => setCredit(p)} />`)}<//>
        ${share && share.totalCents >= 100 && html`<${Quiet}>Set aside about $${Math.floor((share.totalCents + 50) / 100)} of the last payment for ${share.gstCents > 0 ? 'tax and GST' : 'tax'}.<//>`}`}
    </div><div><a class="pages" href=${`#/invoice/${id}/paper`} aria-label="See every page"><${Pages} paper=${invoicePaper(data, invoice)} logo=${logo} /></a></div></div>
    ${asking === 'SEND' && html`<${SendInvoice} invoice=${invoice} onClose=${close} />`}
    ${(asking === 'PAY' || asking === 'REFUND') && html`<${PaymentDialog} summary=${summary} refund=${asking === 'REFUND'} onClose=${close} onSaved=${p => go(`receipt/${p}`)} />`}
    ${asking === 'REMIND' && html`<${MessageDialog} title="Remind them" client=${client} to=${emailFor(client, invoice)} subject=${`Payment reminder for ${invoice.number}`} message=${reminderMessage(data, summary, today)} onClose=${close} />`}
    ${asking === 'ACCEPT' && html`<${Confirm} title="Make an invoice from this quote?" yes="Make invoice" onClose=${close} onYes=${async () => { close(); const { done, result } = await act(s => acceptQuote(s, data, invoice, today)); if (done) go(`invoice/${result}`); }}>
      ${`The quote will be marked as accepted${going === 0 ? '' : going === 1 ? ' and its booking as confirmed' : ` and its ${going} bookings as confirmed`}. ${payer && payer.id !== invoice.clientId ? `The invoice goes to ${payer.name.trim()}. ` : ''}You can check the invoice before you send it.`}<//>`}
    ${asking === 'VOID' && html`<${Confirm} title=${`Void ${invoice.number}?`} yes="Void" onClose=${close} onYes=${() => { close(); setStatus('VOID'); }}>
      ${`It will stop counting as money owed, and stays in your records.${summary.paidCents > 0 ? ` The ${asMoney(summary.paidCents)} you received still counts as income. If you gave it back, record a refund.` : ''}`}<//>`}
    ${asking === 'DELETE' && html`<${Confirm} title=${`Delete ${invoice.number}?`} yes="Delete" danger onClose=${close} onYes=${() => { close(); remove(`${isQuote ? 'Quote' : 'Invoice'} ${invoice.number}, ${client?.name ?? ''}`, s => deleteInvoice(s, invoice), 'money'); }}>${DELETED_NOTE}<//>`}
    ${credit && html`<${CreditDialog} payment=${credit} onClose=${() => setCredit(null)} />`}
  <//>`;
}
function Covered({ booking: b }) {
  const { data, today } = useHarpy();
  return html`<${Row} title=${data.titleOf(b)} detail=${[asShortDate(b.date, today), b.venue].filter(t => t.trim()).join(', ')} string=${bookingString(b)} under=${!isActive(b) && BOOKING_STATUSES[b.status]} href=${`#/booking/${b.id}`} />`;
}
export function InvoicePaper({ id }) {
  const { data } = useHarpy(), [sending, setSending] = useState(false), invoice = data.invoice(id);
  if (!invoice) return html`<${Missing} />`;
  return html`<${PaperScreen} title=${invoice.number} back=${`invoice/${id}`} paper=${invoicePaper(data, invoice)} save=${{ label: 'Send', run: () => setSending(true) }} />${sending && html`<${SendInvoice} invoice=${invoice} onClose=${() => setSending(false)} />`}`;
}
export function Receipt({ id }) {
  const { data, today } = useHarpy(), [asking, setAsking] = useState(''), payment = data.payments.find(p => p.id === id && p.creditInvoiceId === null), invoice = payment && data.invoice(payment.invoiceId);
  if (!invoice) return html`<${Missing} />`;
  const paper = receiptPaper(data, payment), refund = payment.amountCents < 0, close = () => setAsking('');
  return html`<${PaperScreen} title=${paper.title} back=${`invoice/${invoice.id}`} paper=${paper} save=${{ label: 'Send receipt', run: () => setAsking('SEND') }} actions=${html`<${IconButton} icon="edit" label=${refund ? 'Edit refund' : 'Edit payment'} onClick=${() => setAsking('EDIT')} />`} />
    ${asking === 'SEND' && html`<${SendDialog} paper=${paper} client=${data.client(invoice.clientId)} to=${emailFor(data.client(invoice.clientId), invoice)} message=${receiptMessage(data, payment)} onClose=${close} />`}
    ${asking === 'EDIT' && html`<${PaymentDialog} summary=${summarise(data, invoice, today)} payment=${payment} refund=${refund} onDeleted=${`invoice/${invoice.id}`} onClose=${close} />`}`;
}

// The form

export function EditInvoice({ id, quote, booking, client, toBill }) {
  const { data, today, finish } = useHarpy(), stored = data.invoice(id), [tried, setTried] = useState(false), [previewing, setPreviewing] = useState(false), logo = useLogo(data.branding.logoFile), [newClient, setNewClient] = useState(null);
  const [form, change] = useDraft(() => (id ? stored && invoiceFormFor(data, stored) : newInvoiceForm(data, { quote: Boolean(quote), bookingId: booking ?? null, clientId: client ?? null, toBill: Boolean(toBill) }, today)), stored);
  const edit = next => change(f => withDepositShare(typeof next === 'function' ? next(f) : next));
  if (id && !stored) return html`<${Missing} />`;
  const { invoice } = form, isQuote = invoice.kind === 'QUOTE', noun = nounOf(invoice), set = change => edit(editInvoice(form, change)), found = invoiceProblems(newClient?.name.trim() ? editInvoice(form, { clientId: 'new' }) : form, numberProblem(data, form)), shown = tried ? found : { lines: {} }, total = formTotal(form), draft = invoice.status === 'DRAFT';
  const credit = isQuote ? 0 : sum(creditsFor(data, invoice.clientId).filter(c => isOwedCredit(c) && c.from.id !== invoice.id), c => c.cents);
  const save = () => {
    setTried(true);
    if (found.first) return setPreviewing(false);
    finish(s => saveInvoice(s, data, newClient ? editInvoice(form, { clientId: s.put('clients', trimmedClient(newClient)) }) : form), id ? null : made => `invoice/${made}`, id ? `invoice/${id}` : 'money');
  };
  const label = draft ? 'Save draft' : 'Save';
  return html`<${Screen} title=${id ? `Edit ${stored.number}` : `New ${noun}`} back=${id ? `invoice/${id}` : 'money'} save=${{ label, run: save, problem: shown.first, beside: html`<${Button} kind="plain" icon="contract" onClick=${() => setPreviewing(true)}>Preview<//>` }}>
    ${invoice.status === 'SENT' && html`<${Quiet}>You’ve already sent this ${noun}. If you change it, send your client the new PDF.<//>`}
    <${ForWhom} ...${{ form, edit, newClient, setNewClient }} error=${shown.client} />
    <${SectionTitle}>What it’s for<//>
    <div class="lines">${form.lines.map(l => html`<${Line} key=${l.key} line=${l} error=${shown.lines[l.key]} onChange=${change => edit(f => editLine(f, l.key, change))} onRemove=${() => edit(withoutLine(data, form, l))} />`)}</div>
    <${AddLines} form=${form} edit=${edit} />
    <${Panel}><${Fact} label="Total" value=${asMoney(total)} strong />${invoice.includesGst > 0 && html`<${Fact} label="Includes GST of" value=${asMoney(gstIn(total))} />`}<//>
    ${credit > 0 && html`<${Quiet}>${data.client(invoice.clientId)?.name} has ${asMoney(credit)} in credit. You can put it towards this once you’ve saved it.<//>`}
    ${(data.settings.gstRegistered || invoice.includesGst) > 0 && html`<${Switch} label="Prices include GST" on=${invoice.includesGst} onChange=${includesGst => set({ includesGst })} />`}
    <${CallsAndTimes} ...${{ form, set }} />
    <${Dates} ...${{ form, edit, set, shown, total }} />
    <${Field} label="Note to client" lines=${2} value=${invoice.notes} onChange=${notes => set({ notes })} help="Printed at the bottom" />
    <${SectionTitle}>For your tax records<//>
    <${Chips} label="Kind of income" value=${invoice.incomeType} choices=${INCOME_TYPES} onChange=${incomeType => set({ incomeType })} />
    ${previewing && html`<${Dialog} wide title="Preview" onClose=${() => setPreviewing(false)} buttons=${html`<${Button} kind="plain" onClick=${() => setPreviewing(false)}>Keep editing<//><${Button} kind="main" onClick=${save}>${label}<//>`}>
      ${found.first && html`<p>Before you can save: ${found.first.charAt(0).toLowerCase()}${found.first.slice(1)}.</p>`}<div class="pages"><${Pages} paper=${formPaper(data, form)} logo=${logo} /></div><//>`}
  <//>`;
}
function ForWhom({ form, edit, newClient, setNewClient, error }) {
  const { data, today } = useHarpy(), { invoice } = form, [picking, setPicking] = useState(false), chosen = data.client(invoice.clientId);
  const bookings = bookingsToChoose(data, invoice.clientId, invoice.bookingId), noun = nounOf(invoice), covered = form.covers.map(b => data.booking(b)).filter(Boolean);
  const about = covered.length ? covered : [data.booking(invoice.bookingId)].filter(Boolean), another = goesToAnother(data, about, newClient ? null : invoice.clientId, noun, newClient?.name);
  return html`<${SectionTitle} action=${newClient && html`<${Button} kind="plain" onClick=${() => setPicking(true)}>Choose another<//>`}>Client<//>
    ${newClient ? html`<${ClientBasics} client=${newClient} onChange=${more => setNewClient({ ...newClient, ...more })} nameError=${error && 'Add a name so you can find them again.'} />`
      : html`<${Rows}><${Row} icon="people" title=${chosen ? nameAndBusiness(chosen) : 'Choose a client'} detail=${chosen ? 'Change' : 'Or add a new one'} onClick=${() => setPicking(true)} /><//>${error && html`<p class="error">${error}</p>`}`}
    ${!data.booking(invoice.bookingId) && html`<${SeveralBookings} form=${form} edit=${edit} />`}
    ${!form.covers.length && bookings.length > 0 && html`<${Choice} label="Booking" value=${data.booking(invoice.bookingId)?.id ?? null} choices=${[[null, 'Not for a booking'], ...bookings.map(b => [b.id, `${data.titleOf(b)}, ${asShortDate(b.date, today)}`])]} onChange=${b => edit(withBooking(data, form, data.booking(b)))} />`}
    ${another && html`<${Quiet}>${another}<//>`}
    ${picking && html`<${ClientPicker} none="" onClose=${() => setPicking(false)} onPick=${c => { setPicking(false); setNewClient(null); edit(withClient(data, form, c.id)); }} onNew=${name => { setPicking(false); setNewClient({ ...NEW_CLIENT, name }); edit(withClient(data, form, null)); }} />`}`;
}
/** Which of the client's bookings this is for, or how many could go on it. Nothing for a client with a single event. */
function SeveralBookings({ form, edit }) {
  const { data, today } = useHarpy(), [choosing, setChoosing] = useState(false), { invoice } = form, isQuote = invoice.kind === 'QUOTE', covered = form.covers.map(b => data.booking(b)).filter(Boolean);
  // Whoever they pay for as well as their own.
  const theirs = distinct([invoice.clientId, ...covered.map(isQuote ? contactOf : payerOf), ...paysFor(data, invoice.clientId)]);
  const open = sorted(distinct(theirs.flatMap(c => (isQuote ? quotable(data, c, today) : billable(data, c, today, invoice.id ?? null)))), startOf), now = isQuote ? [] : theirs.flatMap(c => toBillNow(data, c, today));
  if (!covered.length && (!invoice.clientId || (open.length < 2 && (isQuote || !open.some(b => b.type === 'LESSON'))))) return null;
  const enquiries = open.filter(b => b.status === 'ENQUIRY');
  return html`<${Panel}>${covered.length ? html`<b>For ${bookingCount(covered)}</b><p>${asDates(covered.map(b => b.date))}</p>` : html`<b>${isQuote ? `${bookingCount(open)} coming up` : waitingToBill(now, open.filter(b => b.date >= today), open)}</b><p>Choose which ones this is for, and Harpy fills in the dates.</p>`}
      <div class="buttons-row end"><${Button} kind="plain" onClick=${() => setChoosing(true)}>${covered.length ? 'Change' : `Choose ${open.every(b => b.type === 'LESSON') ? 'lessons' : 'bookings'}`}<//></div><//>
    ${choosing && html`<${BookingsDialog} bookings=${distinct([...open, ...covered])} now=${now} forQuote=${isQuote} ticked=${covered.length ? covered : isQuote ? (enquiries.length ? enquiries : open) : now} onClose=${() => setChoosing(false)} onDone=${chosen => { setChoosing(false); edit(withBookings(data, form, chosen)); }} />`}`;
}
function BookingsDialog({ bookings, now, forQuote, ticked, onDone, onClose }) {
  const { data, today } = useHarpy(), [first] = useState(ticked.map(b => b.id)), [chosen, setChosen] = useState(first), all = sorted(bookings, startOf), ahead = all.filter(b => forQuote || b.date > today), been = all.filter(b => !ahead.includes(b));
  // Older ones are only there in case an earlier invoice missed them.
  // A year of weekly lessons is easier to tick a term at a time.
  const terms = byTerm(ahead);
  const isLikely = b => now.includes(b) || first.includes(b.id) || b.date === today, likely = been.filter(isLikely), older = been.filter(b => !isLikely(b));
  const Group = ({ title, group }) => {
    const ids = group.map(b => b.id), every = ids.every(b => chosen.includes(b));
    return ids.length > 0 && html`${title && html`<div class="section"><b>${title}</b><${Button} kind="plain" onClick=${() => setChosen(every ? chosen.filter(b => !ids.includes(b)) : distinct([...chosen, ...ids]))}>${every ? 'Untick all' : 'Tick all'}<//></div>`}
      ${group.map(b => html`<label class="row" key=${b.id}><input class="tick" type="checkbox" checked=${chosen.includes(b.id)} onChange=${e => setChosen(e.target.checked ? [...chosen, b.id] : chosen.filter(c => c !== b.id))} /><span class="words"><b>${asShortDate(b.date, today)}, ${asTime(b.startMinute)}</b><span>${lineName(data, b)}</span></span></label>`)}`;
  };
  return html`<${FormDialog} title=${`Which ${bookings.every(b => b.type === 'LESSON') ? 'lessons' : 'bookings'}?`} save=${chosen.length ? `Use ${chosen.length}` : first.length ? 'Use none' : 'Use'} canSave=${chosen.length > 0 || first.length > 0} onClose=${onClose} onSave=${() => onDone(bookings.filter(b => chosen.includes(b.id)))}>
    ${Group({ title: !ahead.length && !older.length ? '' : 'Not invoiced yet', group: likely })}${terms.length < 2 ? Group({ title: forQuote ? 'Coming up' : 'Still to come', group: ahead }) : terms.map(t => Group({ title: `${asShortDate(t[0].date, today)} to ${asShortDate(t.at(-1).date, today)}`, group: t }))}
    ${Group({ title: !likely.length && !ahead.length ? '' : older.every(b => b.type === 'LESSON') ? 'Before your last invoice for lessons' : 'Others without an invoice', group: older })}<//>`;
}
function Line({ line, error, onChange, onRemove }) {
  const off = line.kind === 'DISCOUNT', close = html`<${IconButton} icon="close" label="Remove item" onClick=${onRemove} />`;
  return html`<div class="entry"><${Field} label=${off ? 'Discount' : 'Item'} lines=${2} value=${line.description} onChange=${description => onChange({ description })} error=${error} />
    ${off ? html`<span></span><span></span><${MoneyField} label="Amount off" cents=${line.cents} onChange=${cents => onChange({ cents })} />${close}`
      : html`<span class="total">${line.quantity > 1 && asMoney(line.quantity * line.cents)}</span><${NumberIn} label="Quantity" least=${1} most=${999} value=${line.quantity} onChange=${quantity => onChange({ quantity })} />
        <${MoneyField} label=${line.quantity > 1 ? 'Price each' : 'Price'} cents=${line.cents} onChange=${cents => onChange({ cents })} />${close}`}</div>`;
}
function AddLines({ form, edit }) {
  const { data } = useHarpy(), [asking, setAsking] = useState(''), close = () => setAsking(''), also = alsoLastTime(data, form);
  return html`${also.length > 0 && html`<${Quiet}>Their last invoice for ${form.covers.every(b => data.booking(b)?.type === 'LESSON') ? 'lessons' : 'bookings'} also had ${asSentence(also.map(l => firstLine(l.description)))}.<//>`}
    <div class="buttons-row">${also.map(l => html`<${Button} key=${l.key} icon="add" onClick=${() => edit(addLine(form, l))}>${firstLine(l.description)}<//>`)}<${Button} icon="add" onClick=${() => setAsking('LIST')}>From price list<//><${Button} icon="add" onClick=${() => edit(addLine(form, newLine()))}>Item<//><${Button} icon="add" onClick=${() => setAsking('TRAVEL')}>Travel<//>
      ${!form.lines.some(l => l.kind === 'DISCOUNT') && html`<${Button} icon="add" onClick=${() => edit(addLine(form, newLine('DISCOUNT', { description: 'Discount' })))}>Discount<//>`}</div>
    ${asking === 'LIST' && html`<${Dialog} title="Price list" onClose=${close} buttons=${html`<${Button} kind="plain" onClick=${close}>Cancel<//>`}><${Rows}>${data.packages.map(p => html`<${Row} key=${p.id} title=${p.name} detail=${p.description} trailing=${asMoney(p.priceCents)} onClick=${() => { close(); edit(addPackage(form, p)); }} />`)}
      ${!data.packages.length && html`<${Quiet}>Add what you usually charge to your price list, under Money, and choose it from here.<//>`}<//><//>`}
    ${asking === 'TRAVEL' && html`<${TravelDialog} form=${form} onClose=${close} onAdd=${line => { close(); edit(addInstead(form, line)); }} />`}`;
}
function TravelDialog({ form, onAdd, onClose }) {
  const { data } = useHarpy(), [tenths, setTenths] = useState(drivenKmTenths(distinct([...form.covers, form.invoice.bookingId]).map(b => data.booking(b)).filter(Boolean))), [rate, setRate] = useState(data.settings.travelFeeCentsPerKm), fee = travelCents(tenths, rate);
  return html`<${FormDialog} title="Add travel" save="Add" canSave=${fee > 0} onClose=${onClose} onSave=${() => onAdd(travelLine(tenths, rate))}>
    <${KmField} label="Distance, there and back" tenths=${tenths} onChange=${setTenths} /><${MoneyField} label="Fee per km" cents=${rate} onChange=${setRate} help=${data.settings.travelFeeCentsPerKm === 0 && 'Set your usual fee in Settings'} /><${Fact} label="Travel fee" value=${asMoney(fee)} strong /><//>`;
}
const MOST_CALLS = 999;
/** How many rehearsals and shows it's for, and the times on the day. The client sees them, and none of it changes the price. */
function CallsAndTimes({ form, set }) {
  // Stays once it's there, because clearing the number to type another makes it 0 for a moment.
  const { data } = useHarpy(), { invoice } = form, sets = setsOf(invoice), [showsOther, setShowsOther] = useState(invoice.otherCalls > 0);
  const calls = (label, column) => html`<${NumberIn} label=${label} most=${MOST_CALLS} value=${invoice[column]} onChange=${n => set({ [column]: n })} />`;
  const removable = (label, onRemove, fields, key) => html`<div class="removable" key=${key}>${fields}<${IconButton} icon="close" label=${label} onClick=${onRemove} /></div>`;
  const time = (label, column) => invoice[column] !== null && removable(`Remove ${label.toLowerCase()}`, () => set({ [column]: null }), html`<${TimeField} label=${label} minute=${invoice[column]} onChange=${m => set({ [column]: m })} />`);
  const put = next => set({ setTimes: storedSets(next) }), add = (label, onClick) => html`<${Button} icon="add" onClick=${onClick}>${label}<//>`;
  return html`<${SectionTitle}>Calls and times<//>
    <${Quiet}>Your client sees these on the ${nounOf(invoice)}. They don’t change the price.<//>
    <${Pair}>${calls('Rehearsals', 'rehearsals')}${calls('Shows', 'shows')}<//>
    ${showsOther && calls('Other calls', 'otherCalls')}
    ${showsOther && invoice.otherCalls > 0 && html`<${OtherField} label="What were they?" value=${invoice.otherCallsName} onChange=${otherCallsName => set({ otherCallsName })} past=${pastCalls(data)} otherwise="other calls" example="recording sessions" capitals="none" />`}
    ${time('Call time', 'callMinute')}${time('Sound check', 'soundCheckMinute')}
    ${sets.map((s, i) => {
      const name = sets.length > 1 ? `Set ${i + 1}` : 'Set', change = to => put(sets.map((old, at) => (at === i ? { ...old, ...to } : old)));
      return removable(`Remove ${name.toLowerCase()}`, () => put(sets.filter((_, at) => at !== i)), html`<${Pair}><${TimeField} label=${`${name} starts`} minute=${s.start} onChange=${start => change({ start })} /><${TimeField} label=${`${name} ends`} minute=${s.end} onChange=${end => change({ end })} /><//>`, i);
    })}
    <div class="buttons-row">${invoice.callMinute === null && add('Call time', () => set({ callMinute: likelyCall(data, form) }))}${invoice.soundCheckMinute === null && add('Sound check', () => set({ soundCheckMinute: likelySoundCheck(data, form) }))}
      ${add(sets.length ? 'Another set' : 'Set time', () => put([...sets, nextSet(data, form)]))}${!showsOther && add('Other calls', () => setShowsOther(true))}</div>`;
}
/** Long enough for any system's numbers, and short enough for one line on paper. */
const MOST_NUMBER = 24;
function Dates({ form, edit, set, shown, total }) {
  const { data, today } = useHarpy(), { invoice, asksDeposit } = form, isQuote = invoice.kind === 'QUOTE', problem = text => text && html`<p class="error">${text}</p>`;
  // Harpy numbers a new one itself, so this is only for one that was sent some other way first.
  const showsNumber = invoice.issueDate < today || invoice.number !== (data.invoice(invoice.id)?.number ?? '');
  return html`<${SectionTitle}>${isQuote ? 'Dates and deposit' : 'Getting paid'}<//>
    <${DateField} label=${isQuote ? 'Quote date' : 'Invoice date'} day=${invoice.issueDate} onChange=${day => edit(withIssueDate(data, form, day))} />
    ${showsNumber && html`<${Field} label=${isQuote ? 'Quote number' : 'Invoice number'} value=${invoice.number} onChange=${number => set({ number: number.slice(0, MOST_NUMBER) })} capitals="characters" error=${shown.number}
      help=${!invoice.id && 'If you sent it before you had Harpy, type the number it had. Leave this empty for the next one.'} />`}
    <${Switch} label="Ask for a deposit" on=${asksDeposit} onChange=${on => edit(withDeposit(data, form, Boolean(on)))} help=${isQuote ? 'To hold the date once they accept' : 'Paid before the balance'} />
    ${asksDeposit && html`<${MoneyField} label="Deposit" cents=${invoice.depositCents} onChange=${depositCents => edit(editInvoice({ ...form, depositPercent: 0 }, { depositCents }))} error=${shown.deposit} />
      ${total > 0 && html`<${Chips} label="Share of the total" value=${form.depositPercent} choices=${DEPOSIT_PERCENTS.map(p => [p, `${p}%`])} onChange=${p => edit(withDepositShare(form, p))} />`}
      ${!isQuote && html`<${DateField} label="Deposit due" day=${invoice.depositDueDate ?? invoice.issueDate} onChange=${depositDueDate => set({ depositDueDate })} />${problem(shown.depositDate)}`}`}
    <${DateField} label=${isQuote ? 'Quote ends' : asksDeposit ? 'Balance due' : 'Payment due'} day=${invoice.dueDate} onChange=${dueDate => set({ dueDate })} />${problem(shown.dueDate)}`;
}

/* What is owed and what came in, all the quotes and invoices, the price list, and lessons to invoice. */
import { Button, Chips, Confirm, Dialog, Empty, Fact, Field, Figure, FirstFew, FormDialog, Labelled, MoneyField, Panel, QuickActions, Quiet, Row, Rows, Screen, SearchBox, SectionTitle, Suggestions, html, useFilledIn, useHarpy, useMemo, useState } from '../ui.js';
import { asMoney, asSentence, asShortDate, asTime, dateOf, groupBy, monthLabel, monthName, sum, yearLabel, yearOf } from '../formats.js';
import { lessonsToBill, lessonsWithoutClient, matchesSearch, receivedByMonth, summarise, unpaidInvoices, whenDue } from '../sums/billing.js';
import { lessonCount } from '../sums/planning.js';
import { asDates } from '../sums/wording.js';
import { InvoiceRow, STATE_TONES } from './parts.js';

const SHOW = { ALL: 'All', INVOICE: 'Invoices', QUOTE: 'Quotes', DRAFT: 'Drafts' };
/** From this many documents on, there is a search box and a heading for each month. */
const MANY = 9;
/** How many of them to list. Years of them at once are slow to draw on a phone. Kept here so that coming back from one finds the same list. */
let listing = 100;

export function Money() {
  const { data, today } = useHarpy(), [show, setShow] = useState('ALL'), [search, setSearch] = useState(''), [adding, setAdding] = useState(false), [most, setMost] = useState(listing);
  const unpaid = unpaidInvoices(data, today), toBill = lessonsToBill(data, today), nobodys = lessonsWithoutClient(data, today).length, many = data.invoices.length >= MANY;
  const names = [...toBill.map(w => w.client.name), ...(nobodys ? [`${nobodys} with no client`] : [])], overdue = unpaid.filter(s => s.state === 'OVERDUE');
  const listed = data.invoices.map(i => summarise(data, i, today)).filter(s => show === 'ALL' || (show === 'DRAFT' ? s.invoice.status === 'DRAFT' : s.invoice.kind === show)).filter(s => !many || matchesSearch(data, s, search));
  const months = many ? groupBy(listed.slice(0, most), s => monthLabel(s.invoice.issueDate)) : new Map([['', listed]]);
  const row = ({ invoice }) => html`<${InvoiceRow} key=${invoice.id} invoice=${invoice} title=${data.client(invoice.clientId)?.name ?? ''} detail=${`${invoice.number}, ${asShortDate(invoice.issueDate, today)}`} />`;
  return html`<${Screen} title="Money" wide add=${{ label: 'New', run: () => setAdding(true) }}>
    <div class="columns"><div>
      <${Panel}><${Figure} label="Owed to you" value=${asMoney(sum(unpaid, s => s.owingCents))} />
        ${overdue.length ? html`<b class="error">${asMoney(sum(overdue, s => s.nextDue.cents))} is overdue</b>` : unpaid.length ? html`<${Quiet}>Nothing is overdue<//>` : data.invoices.some(i => i.kind === 'INVOICE' && i.status === 'SENT') && html`<p class="good">Everyone has paid</p>`}<//>
      ${names.length > 0 && html`<${Rows}><${Row} title=${`${lessonCount(sum(toBill, w => w.lessons.length) + nobodys)} to invoice`} detail=${names.length <= 3 ? asSentence(names) : `${names.slice(0, 2).join(', ')} and ${names.length - 2} more`} string="lesson" href="#/lessons-to-bill" /><//>`}
      ${unpaid.length > 0 && html`<${SectionTitle}>Who owes you<//><${Rows}>${unpaid.map(s => html`<${UnpaidRow} key=${s.invoice.id} summary=${s} />`)}<//>`}
      ${data.payments.length > 0 && html`<${Received} />`}
    </div><div>
      <${QuickActions} actions=${[{ label: 'Expenses', icon: 'newExpense', href: '#/expenses' }, { label: 'Trips', icon: 'car', href: '#/trips' }, { label: 'Prices', icon: 'packages', href: '#/packages' }, { label: 'Contracts', icon: 'contract', href: '#/contracts' }]} />
      ${!data.invoices.length ? html`<${Empty} title="No quotes or invoices yet" action=${{ label: 'New invoice', href: '#/invoice/new' }}>Make a quote for a new client, or go straight to an invoice.<//>` : html`
        <${SectionTitle}>Quotes and invoices<//>
        ${many && html`<${SearchBox} hint="Search names, numbers, amounts" value=${search} onChange=${setSearch} />`}
        <${Chips} label="Show" value=${show} choices=${SHOW} onChange=${setShow} />
        ${!listed.length && html`<${Quiet}>${search.trim() ? `Nothing matches “${search.trim()}”.` : 'None to show.'}<//>`}
        ${[...months].map(([month, all]) => html`${month && html`<${Quiet}>${month}<//>`}<${Rows}>${all.map(row)}<//>`)}
        ${many && listed.length > most && html`<${Button} kind="plain" onClick=${() => setMost((listing = most + 200))}>Show older<//>`}`}
    </div></div>
    ${adding && html`<${Dialog} title="What do you need?" onClose=${() => setAdding(false)} buttons=${html`<${Button} kind="plain" onClick=${() => setAdding(false)}>Cancel<//>`}><${Rows}>
      <${Row} icon="newExpense" title="Invoice" href="#/invoice/new" /><${Row} icon="newInvoice" title="Quote" href="#/invoice/new?quote=1" /><${Row} icon="contract" title="Contract" href="#/contract/new" /><//><//>`}
  <//>`;
}
export function UnpaidRow({ summary }) {
  const { data, today } = useHarpy(), { invoice, nextDue: due } = summary, tone = STATE_TONES[summary.state];
  const detail = due.isDeposit ? `Deposit for ${invoice.number}, then ${asMoney(summary.owingCents - due.cents)} by ${asShortDate(invoice.dueDate, today)}` : summary.paidCents > 0 ? `Balance of ${invoice.number}` : invoice.number;
  return html`<${Row} title=${data.client(invoice.clientId)?.name ?? ''} detail=${detail} trailing=${asMoney(due.cents)} under=${whenDue(due, today)} tone=${tone} string=${tone} href=${`#/invoice/${invoice.id}`} />`;
}
/** This financial year's payments by month. */
function Received() {
  const { data, today } = useHarpy(), year = yearOf(today), months = receivedByMonth(data, year), now = dateOf(today), [picked, setPicked] = useState(Math.max(0, months.findIndex(m => m.month === now.month && m.year === now.year)));
  const most = Math.max(1, ...months.map(m => m.cents)), name = m => `${monthName(m.month)} ${m.year}`;
  return html`<${Panel}><${Figure} label=${`Received in ${yearLabel(year)}`} value=${asMoney(sum(months, m => m.cents))} />
    <${Fact} label=${name(months[picked])} value=${asMoney(months[picked].cents)} />
    <div class="months" role="radiogroup" aria-label="Months">${months.map((m, i) => html`<button type="button" role="radio" aria-checked=${i === picked} aria-label=${`${name(m)}, ${asMoney(m.cents)}`} title=${`${name(m)}, ${asMoney(m.cents)}`} onClick=${() => setPicked(i)}>
      <span><i style=${{ height: `${Math.max(0, (m.cents / most) * 100)}%` }}></i></span><small aria-hidden="true">${monthName(m.month)[0]}</small></button>`)}</div><//>`;
}

/** Everyone who has had lessons that no invoice asks for yet. */
export function LessonsToBill() {
  const { data, today, act } = useHarpy(), waiting = lessonsToBill(data, today), nobodys = lessonsWithoutClient(data, today), [settling, setSettling] = useState(null);
  return html`<${Screen} title="Lessons to invoice" back="money">
    ${!waiting.length && !nobodys.length && html`<${Empty} title="All invoiced">Lessons from your calendar appear here once they’ve happened, until an invoice covers them.<//>`}
    ${waiting.map(({ client, lessons }) => html`<${Panel} key=${client.id}><h3>${client.name}</h3><${Labelled} label=${lessonCount(lessons.length)}>${asDates(lessons.map(l => l.date))}<//>
      <div class="buttons-row end"><${Button} kind="plain" onClick=${() => setSettling({ who: client.name, lessons })}>No invoice needed<//><${Button} href=${`#/invoice/new?client=${client.id}&toBill=1`}>Make invoice<//></div><//>`)}
    ${nobodys.length > 0 && html`<${SectionTitle} action=${html`<${Button} kind="plain" onClick=${() => setSettling({ who: 'someone', lessons: nobodys })}>No invoice needed<//>`}>No client chosen<//>
      <${Quiet}>Choose who pays for these, and you can invoice them.<//>
      <${FirstFew} items=${nobodys} more=${`Show all ${nobodys.length}`}>${b => html`<${Row} key=${b.id} title=${data.titleOf(b)} detail=${asTime(b.startMinute)} trailing=${asShortDate(b.date, today)} string="lesson" href=${`#/booking/${b.id}/edit`} />`}<//>`}
    ${settling && html`<${Confirm} title=${`No invoice for ${settling.lessons.length === 1 ? 'this lesson' : `these ${lessonCount(settling.lessons.length)}`}?`} yes="No invoice needed" onClose=${() => setSettling(null)}
      onYes=${() => { const { lessons } = settling; setSettling(null); act(s => lessons.forEach(b => s.put('bookings', { id: b.id, noCharge: 1 }))); }}>
      ${`Choose this if they were free, or ${settling.who} has already paid you another way. If you were paid, add it under Other income on the Tax tab, so that it counts. Harpy won’t ask about them again, and you can change your mind on each booking.`}<//>`}
  <//>`;
}

const IDEAS = ['Ceremony', 'Ceremony and drinks', 'Reception', 'Funeral service', '45 minute lesson'];
export function Packages() {
  const { data } = useHarpy(), [editing, setEditing] = useState(null), start = { name: '', description: '', priceCents: 0 };
  return html`<${Screen} title="Price list" back="money" add=${data.packages.length && { label: 'Add package', run: () => setEditing(start) }}>
    ${data.packages.length ? html`<${Rows}>${data.packages.map(p => html`<${Row} key=${p.id} title=${p.name} detail=${p.description} trailing=${asMoney(p.priceCents)} onClick=${() => setEditing(p)} />`)}<//>`
      : html`<${Empty} title="Your price list is empty" action=${{ label: 'Add package', run: () => setEditing(start) }}>Add what you offer, such as a ceremony or a 45 minute lesson, then drop it into any quote or invoice.<//>`}
    ${editing && html`<${PackageDialog} original=${editing} onClose=${() => setEditing(null)} />`}<//>`;
}
function PackageDialog({ original, onClose }) {
  const { data, act, remove } = useHarpy(), now = data.packages.find(p => p.id === original.id), [draft, set] = useFilledIn(() => now ?? original, now), [tried, setTried] = useState(false);
  const save = async () => {
    setTried(true);
    if (draft.name.trim() && draft.priceCents > 0 && (await act(s => s.put('packages', { ...draft, name: draft.name.trim(), description: draft.description.trim() }))).done) onClose();
  };
  return html`<${FormDialog} title=${original.id ? 'Edit package' : 'Add package'} onSave=${save} onClose=${onClose} onDelete=${original.id && (() => { onClose(); remove(`Package, ${original.name}`, s => s.remove('packages', original.id)); })}>
    <${Field} label="Name" value=${draft.name} onChange=${name => set({ name })} error=${tried && !draft.name.trim() && 'Give it a name'} />
    ${!original.id && !draft.name.trim() && html`<${Suggestions} words=${IDEAS.filter(i => !data.packages.some(p => p.name.toLowerCase() === i.toLowerCase()))} onPick=${name => set({ name })} />`}
    <${Field} label="What’s included" lines=${2} value=${draft.description} onChange=${description => set({ description })} />
    <${MoneyField} label="Price" cents=${draft.priceCents} onChange=${priceCents => set({ priceCents })} help=${data.settings.gstRegistered && 'Including GST'} error=${tried && draft.priceCents <= 0 && 'Enter a price'} />
    ${original.id && html`<${Quiet}>Quotes and invoices you’ve already made won’t change.<//>`}<//>`;
}

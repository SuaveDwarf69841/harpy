/* Agreements: writing them, signing them on this screen or on paper, and the usual wording they start from. */
import { Button, Chips, Choice, Confirm, DateField, Empty, Field, FirstFew, FormDialog, Icon, IconButton, Labelled, Menu, Panel, QuickActions, Quiet, Row, Rows, Screen, SectionTitle, cx, html, useDraft, useHarpy, useRef, useState } from '../ui.js';
import { contactOf } from '../data.js';
import { asLongDate, asShortDate, filled, sorted } from '../formats.js';
import { CONTRACT_KINDS, CONTRACT_STATUSES } from '../words.js';
import { signContract } from '../actions.js';
import { signaturePath } from '../paper.js';
import { bookingsToChoose, goesToAnother } from '../sums/billing.js';
import { nameAndBusiness } from '../sums/clients.js';
import { BLANK, DETAILS, NOT_LEGAL_ADVICE, blanksIn, bookingsUnder, cancelledDates, clausesOf, contractMessage, draftClauses, kindFor, missesDate, newContract, signedText, storedClauses, wordingFor } from '../sums/contracts.js';
import { contractPaper, encodeStrokes, strokesOf } from '../sums/documents.js';
import { asDates } from '../sums/wording.js';
import { Missing } from './missing.js';
import { PaperScreen, SendDialog } from './paper-view.js';
import { DELETED_NOTE } from './parts.js';

const TONES = { DRAFT: 'warning', SIGNED: 'good', CANCELLED: '' };
const UNSIGNED = { status: 'DRAFT', signerName: '', signature: '', signedDate: null, signedMinute: 0, harpistName: '', harpistSignature: '' };

/** Every contract, the ones still to be signed first, and the usual wording. */
export function Contracts() {
  const { data, today, go } = useHarpy(), newest = sorted(data.contracts, c => c.id).reverse(), waiting = newest.filter(c => c.status === 'DRAFT'), others = newest.filter(c => c.status !== 'DRAFT'), add = { label: 'New contract', run: () => go('contract/new') };
  const row = c => {
    const booking = data.booking(c.bookingId), note = c.status === 'CANCELLED' ? CONTRACT_STATUSES.CANCELLED : c.signedDate !== null ? asShortDate(c.signedDate, today) : blanksIn(clausesOf(c.clauses)) ? 'Not finished' : 'Ready to sign';
    return html`<${Row} key=${c.id} title=${data.client(c.clientId)?.name} detail=${booking ? `${data.titleOf(booking)}, ${asShortDate(booking.date, today)}` : CONTRACT_KINDS[c.kind]} trailing=${note} string=${TONES[c.status] || 'outline'} href=${`#/contract/${c.id}`} />`;
  };
  return html`<${Screen} title="Contracts" add=${data.contracts.length > 0 && add}>
    ${!data.contracts.length && html`<${Empty} title="No contracts yet" action=${add}>Harpy writes the first draft from a booking. Your client can sign it on your phone or on this screen, and you both keep a PDF.<//>`}
    ${waiting.length > 0 && html`<${SectionTitle}>To sign<//><${Rows}>${waiting.map(row)}<//>`}
    ${others.length > 0 && html`<${SectionTitle}>Signed<//><${Rows}>${others.map(row)}<//>`}
    <${SectionTitle}>Your usual wording<//>
    <${Rows}>${Object.entries(CONTRACT_KINDS).map(([kind, label]) => html`<${Row} title=${label} detail=${data.contractWordings.some(w => w.kind === kind) ? 'Your own wording' : 'Harpy’s starting wording'} href=${`#/wording/${kind}`} />`)}<//><//>`;
}

/** Picks out the blanks and the words in brackets. */
const marked = text => text.split(/(_{4,}|\[[^[\]]+])/).map((part, i) => (i % 2 ? html`<mark class=${part.startsWith('_') ? 'blank' : 'detail'}>${part}</mark>` : part));
const headed = (clause, i) => `${i + 1}. ${clause.heading}`.trim();
const Clauses = ({ clauses }) => html`<${Panel} class="agreement">${clauses.map((c, i) => html`<div><h3>${headed(c, i)}</h3><p>${marked(c.text)}</p></div>`)}<//>`;

/** One contract: read it, sign it, send it. */
export function Contract({ id }) {
  const { data, today, act, go, remove } = useHarpy(), contract = data.contract(id), [asking, setAsking] = useState('');
  if (!contract) return html`<${Missing} />`;
  const isDraft = contract.status === 'DRAFT', clauses = clausesOf(contract.clauses), blanks = blanksIn(clauses), client = data.client(contract.clientId), booking = data.booking(contract.bookingId), under = bookingsUnder(data, contract), days = cancelledDates(data, contract, today), edit = `contract/${id}/edit`, close = () => setAsking('');
  const copy = async () => { const { done, result } = await act(s => s.put('contracts', { ...contract, ...UNSIGNED, id: undefined, date: today }), 'This is the copy'); if (done) go(`contract/${result}`); };
  const missing = booking && missesDate(data, contract, today) && `This contract doesn’t mention ${asLongDate(booking.date)}, the day of the booking.`;
  const save = isDraft && blanks ? { label: 'Fill in what’s missing', run: () => go(edit) } : isDraft ? { label: 'Sign now, on this screen', run: () => go(`contract/${id}/sign`) } : contract.status === 'SIGNED' && { label: 'Send the signed copy', run: () => setAsking('SEND') };
  return html`<${Screen} title="Contract" back="contracts" save=${save} actions=${html`${isDraft && html`<${IconButton} icon="edit" label="Edit contract" href=${`#/${edit}`} />`}<${Menu} items=${[
      isDraft && { label: 'Mark as signed on paper', icon: 'check', run: () => setAsking('PAPER') }, contract.status === 'SIGNED' && { label: 'Cancel contract', icon: 'off', run: () => setAsking('CANCEL') },
      { label: 'Make a copy', icon: 'copy', run: copy }, isDraft && { label: 'Delete contract', icon: 'delete', danger: true, run: () => setAsking('DELETE') }]} />`}>
    <div><b class=${TONES[contract.status]}>${CONTRACT_STATUSES[contract.status]}</b><h2 class="who">${client?.name}</h2><${Quiet}>${CONTRACT_KINDS[contract.kind]}<//><p>${contract.signedDate !== null ? signedText(contract) : blanks ? (blanks === 1 ? 'One detail is missing' : `${blanks} details are missing`) : 'Ready to sign'}</p></div>
    <${QuickActions} actions=${some([{ label: 'Preview', icon: 'open', href: `#/contract/${id}/paper` }, isDraft && { label: 'Send to read', icon: 'send', run: () => setAsking('SEND') }])} />
    <${FirstFew} items=${under} more=${`Show all ${under.length}`}>${b => html`<${Row} key=${b.id} title=${data.titleOf(b)} detail=${filled([asShortDate(b.date, today), b.venue]).join(', ')} string=${b.type.toLowerCase()} href=${`#/booking/${b.id}`} />`}<//>
    <${Rows}>${missing && html`<${Row} title="Check the date" detail=${isDraft ? missing : `${missing} To sign a new one, make a copy of it and change the date.`} string="warning" href=${isDraft && `#/${edit}`} />`}
      ${days.length > 0 && html`<${Row} title=${days.length === 1 ? 'Check the date and the fee' : 'Check the dates and the fee'} detail=${`This contract still gives ${asDates(days)}, which ${days.length === 1 ? 'is' : 'are'} cancelled.`} string="warning" href=${`#/${edit}`} />`}<//>
    <${Clauses} clauses=${clauses} />
    ${isDraft && html`<${Quiet}>${NOT_LEGAL_ADVICE}<//>`}
    ${asking === 'SEND' && html`<${SendContract} contract=${contract} onClose=${close} />`}
    ${asking === 'PAPER' && html`<${PaperSigning} contract=${contract} onClose=${close} />`}
    ${asking === 'CANCEL' && html`<${Confirm} title="Cancel this contract?" yes="Cancel contract" no="Keep it" danger onClose=${close} onYes=${() => { close(); act(s => s.put('contracts', { id, status: 'CANCELLED' })); }}>It stays in your records, marked as cancelled. The booking and any invoice don’t change.<//>`}
    ${asking === 'DELETE' && html`<${Confirm} title="Delete this contract?" yes="Delete" danger onClose=${close} onYes=${() => { close(); remove(`Contract, ${client?.name ?? ''}`, s => s.remove('contracts', id), 'contracts'); }}>Nobody has signed it yet. ${DELETED_NOTE}<//>`}<//>`;
}
const some = list => list.filter(Boolean);
const SendContract = ({ contract, onClose }) => { const { data } = useHarpy(); return html`<${SendDialog} paper=${contractPaper(data, contract)} client=${data.client(contract.clientId)} message=${contractMessage(data, contract)} onClose=${onClose} />`; };
export function ContractPaper({ id }) {
  const { data } = useHarpy(), [sending, setSending] = useState(false), contract = data.contract(id);
  if (!contract) return html`<${Missing} />`;
  return html`<${PaperScreen} title="Contract" back=${`contract/${id}`} paper=${contractPaper(data, contract)} save=${{ label: 'Send', run: () => setSending(true) }} />${sending && html`<${SendContract} contract=${contract} onClose=${() => setSending(false)} />`}`;
}
/** For a client who signed a printed copy or sent back a scan. */
function PaperSigning({ contract, onClose }) {
  const { data, today, act } = useHarpy(), [name, setName] = useState(data.client(contract.clientId)?.name ?? ''), [day, setDay] = useState(today);
  return html`<${FormDialog} title="Signed on paper" canSave=${name.trim()} onClose=${onClose} onSave=${() => { onClose(); act(s => signContract(s, data, { ...contract, signerName: name.trim(), signedDate: day }), 'Marked as signed'); }}>
    <p>Keep the paper copy or scan somewhere safe. Harpy only records that it was signed.</p><${Field} label="Who signed it" capitals="words" value=${name} onChange=${setName} /><${DateField} label="Date signed" day=${day} onChange=${setDay} /><//>`;
}

/** Written from a [booking] when there is one. */
export function EditContract({ id, booking: bookingId, client: clientId }) {
  const { data, today, finish } = useHarpy(), stored = data.contract(id), [tried, setTried] = useState(false);
  // [filledIn] is the wording Harpy last filled in. While nobody has changed it, it can follow the choices above it.
  const [{ contract, filledIn }, edit] = useDraft(() => { const c = stored ?? newContract(data, { bookingId, clientId }, today); return { contract: c, filledIn: stored ? draftClauses(data, stored) : c.clauses }; }, stored);
  if (id && stored?.status !== 'DRAFT') return html`<${Missing} />`;
  const set = change => edit({ contract: { ...contract, ...change } }), clauses = clausesOf(contract.clauses), blanks = blanksIn(clauses), problem = !contract.clientId && 'Choose a client';
  const choose = change => { const changed = { ...contract, ...change }, fresh = draftClauses(data, changed); edit({ contract: contract.clauses === filledIn ? { ...changed, clauses: fresh } : changed, filledIn: fresh }); };
  const pickBooking = b => { const booking = data.booking(b); choose({ bookingId: b, clientId: contract.clientId ?? (booking ? contactOf(booking) : null), kind: booking ? kindFor(booking) : contract.kind }); };
  const bookings = bookingsToChoose(data, contract.clientId, contract.bookingId), another = goesToAnother(data, [data.booking(contract.bookingId)].filter(Boolean), contract.clientId, 'contract');
  const save = () => { setTried(true); if (!problem) finish(s => s.put('contracts', { ...contract, clauses: storedClauses(clauses) }), id ? null : c => `contract/${c}`, id ? `contract/${id}` : 'contracts'); };
  return html`<${Screen} title=${id ? 'Edit contract' : 'New contract'} back=${id ? `contract/${id}` : 'contracts'} save=${{ label: 'Save contract', run: save, problem: tried && problem }}>
    <${Chips} label="Kind of agreement" value=${contract.kind} choices=${CONTRACT_KINDS} onChange=${kind => choose({ kind })} />
    ${!data.clients.length ? html`<${Rows}><${Row} title="Add a client first" detail="A contract needs someone to sign it." string="warning" href="#/client/new" /><//>`
      : html`<${Choice} label="Client" value=${contract.clientId} choices=${[...(contract.clientId ? [] : [[null, 'Choose a client']]), ...data.clients.map(c => [c.id, nameAndBusiness(c)])]} onChange=${c => choose({ clientId: c })} error=${tried && problem} />`}
    ${bookings.length > 0 && html`<${Choice} label="Booking" value=${contract.bookingId} choices=${[[null, 'Not for a booking'], ...bookings.map(b => [b.id, `${data.titleOf(b)}, ${asShortDate(b.date, today)}`])]} onChange=${pickBooking} />`}
    ${another && html`<${Quiet}>${another}<//>`}
    <${SectionTitle} action=${contract.clauses !== filledIn && html`<${Button} kind="plain" onClick=${() => set({ clauses: filledIn })}>Start again<//>`}>Wording<//>
    <${Quiet}>Choose a part to change it.${blanks > 0 && ` Fill in the blanks shown as ${BLANK} before anyone signs.`}<//>
    <${ClauseEditor} clauses=${clauses} onChange=${list => set({ clauses: JSON.stringify(list) })} />
    <${Quiet}>${NOT_LEGAL_ADVICE}<//><//>`;
}
/** Shows each part as it reads, and opens one at a time for editing. */
function ClauseEditor({ clauses, onChange, details }) {
  const [open, setOpen] = useState(-1), change = more => onChange(clauses.map((c, i) => (i === open ? { ...c, ...more } : c)));
  return html`${clauses.map((c, i) => (i !== open ? html`<button type="button" class="panel clause" key=${i} onClick=${() => setOpen(i)}><h3>${headed(c, i)}<${Icon} name="edit" /></h3><p>${marked(c.text)}</p></button>`
    : html`<div class="panel" key=${i}><${Field} label="Heading" value=${c.heading} onChange=${heading => change({ heading })} /><${Field} label="Wording" lines=${5} autofocus value=${c.text} onChange=${text => change({ text })} />
        ${details && html`<div class="tags"><small>Add a detail to the end</small><div class="chips">${DETAILS.map(d => html`<button type="button" class="chip" onClick=${() => change({ text: `${c.text.trimEnd()} [${d}]`.trim() })}>${d.charAt(0).toUpperCase() + d.slice(1)}</button>`)}</div></div>`}
        <div class="buttons-row"><${Button} onClick=${() => setOpen(-1)}>Done<//><${Button} kind="danger plain" onClick=${() => { setOpen(-1); onChange(clauses.filter((_, n) => n !== i)); }}>Remove<//></div></div>`))}
    <div><${Button} icon="add" onClick=${() => { onChange([...clauses, { heading: '', text: '' }]); setOpen(clauses.length); }}>Add a part<//></div>`;
}
/** The usual wording that every new contract of this [kind] starts from. */
export function Wording({ kind }) {
  const { data, finish } = useHarpy(), own = data.contractWordings.some(w => w.kind === kind), [{ clauses }, edit] = useDraft(() => ({ clauses: CONTRACT_KINDS[kind] ? wordingFor(data, kind) : [] })), [resetting, setResetting] = useState(false);
  if (!CONTRACT_KINDS[kind]) return html`<${Missing} />`;
  return html`<${Screen} title="Usual wording" back="contracts" save=${{ label: 'Save', run: () => finish(s => s.put('contract_wordings', { kind, clauses: storedClauses(clauses) }), null, 'contracts') }}>
    <h2>${CONTRACT_KINDS[kind]}</h2><p>New contracts start with this. Contracts you’ve already written won’t change.</p><${Quiet}>${NOT_LEGAL_ADVICE}<//>
    <${Panel}><${Labelled} label="Words in [brackets] are filled in from the booking. You can use:">${DETAILS.map(d => `[${d}]`).join('   ')}<//><//>
    <${ClauseEditor} details clauses=${clauses} onChange=${list => edit({ clauses: list })} />
    ${own && html`<div><${Button} kind="plain" onClick=${() => setResetting(true)}>Go back to Harpy’s starting wording<//></div>`}
    ${resetting && html`<${Confirm} title="Go back to the starting wording?" yes="Go back" danger onClose=${() => setResetting(false)} onYes=${() => { setResetting(false); finish(s => s.remove('contract_wordings', kind), null, 'contracts'); }}>Your own wording for this kind of contract will be removed.<//>`}<//>`;
}

// Signing

/** An accidental tap is not a signature. */
const isReal = strokes => strokes.reduce((far, s) => far + s.reduce((n, [x, y], i) => (i ? n + Math.hypot(x - s[i - 1][0], y - s[i - 1][1]) : 0), 0), 0) > 200;
/** White paper with dark ink in dark mode too, so it looks the way it will print. The pad is always 1000 wide and 400 high. */
function SignaturePad({ strokes, onChange, error }) {
  const box = useRef(), now = useRef(strokes);
  now.current = strokes;
  const dot = e => { const r = box.current.getBoundingClientRect(), on = (v, most) => Math.min(most, Math.max(0, Math.round(v * (1000 / r.width)))); return [on(e.clientX - r.left, 1000), on(e.clientY - r.top, 400)]; };
  const keep = list => { now.current = list; onChange(list); };
  const move = e => {
    if (!e.currentTarget.hasPointerCapture(e.pointerId)) return;
    let last = now.current.at(-1);
    // Points closer together than the eye can see are skipped, which keeps a signature to about a kilobyte.
    for (const m of e.getCoalescedEvents?.() ?? [e]) { const [x, y] = dot(m), [px, py] = last.at(-1); if (Math.abs(px - x) + Math.abs(py - y) >= 6) last = [...last, [x, y]]; }
    keep([...now.current.slice(0, -1), last]);
  };
  return html`<div><svg ref=${box} class=${cx('pad', error && 'bad')} viewBox="0 0 1000 400" role="img" aria-label=${strokes.length ? 'Signing pad, signed' : 'Signing pad, empty'} onPointerDown=${e => { e.preventDefault(); e.currentTarget.setPointerCapture(e.pointerId); keep([...now.current, [dot(e)]]); }} onPointerMove=${move}>
      <line x1="60" x2="940" y1="312" y2="312" stroke="#17212B" stroke-opacity=".25" stroke-width="2" />
      ${strokes.length ? html`<path d=${signaturePath(strokes)} fill="none" stroke="#17212B" stroke-width="7" stroke-linecap="round" stroke-linejoin="round" />` : html`<text x="500" y="212" text-anchor="middle" fill="#17212B" fill-opacity=".6" font-size="36">Sign here with a finger or the mouse</text>`}</svg>
    <div class="buttons-row"><span class="error" role="alert">${error}</span><${Button} kind="plain" disabled=${!strokes.length} onClick=${() => keep([])}>Clear<//></div></div>`;
}
/**
 * The harpist signs, then the client reads the agreement and signs it. An electronic signature should show
 * who signed, that they meant to, and that they agreed to sign this way (Electronic Transactions Act 1999,
 * section 10), so the client gives their name, ticks a plain statement and draws a signature, and the date
 * and time are kept.
 */
export function SignContract({ id }) {
  const { data, today, minute, act, goBack } = useHarpy(), contract = data.contract(id), clauses = contract ? clausesOf(contract.clauses) : [], usual = data.branding.signature ?? '';
  const [turn, setTurn] = useState('HARPIST'), [tried, setTried] = useState(false), [leaving, setLeaving] = useState(false), [mine, setMine] = useState(() => ({ name: contract?.harpistName.trim() ? contract.harpistName : data.settings.businessName, ink: strokesOf(usual) })), [theirs, setTheirs] = useState(() => ({ name: data.client(contract?.clientId)?.name ?? '', ink: [], agreed: false }));
  if (!contract || (turn !== 'DONE' && (contract.status !== 'DRAFT' || blanksIn(clauses)))) return html`<${Missing} />`;
  const back = `contract/${id}`, noInk = ink => tried && !isReal(ink) && 'Sign in the box', noName = name => tried && !name.trim() && 'Enter your name';
  if (turn === 'DONE') return html`<${Screen} title="Signed" back=${back} save=${{ label: 'Done', run: () => goBack(back) }}><div class="empty"><${Icon} name="check" /><h2>Thank you${contract.signerName.trim() && `, ${contract.signerName.trim().split(' ')[0]}`}</h2><p>Your copy can be sent to you now.</p></div><//>`;
  if (turn === 'HARPIST') {
    const next = () => { setTried(true); if (!mine.name.trim() || !isReal(mine.ink)) return; const ink = encodeStrokes(mine.ink); if (ink !== usual) act(s => s.put('branding', { id: 1, signature: ink })); setTried(false); setTurn('CLIENT'); };
    return html`<${Screen} title="You sign first" back=${back} save=${{ label: 'Next: your client signs', run: next }}><p>Harpy remembers your signature for next time. Your client signs on the next screen.</p>
      <${Field} label="Your name" capitals="words" value=${mine.name} onChange=${name => setMine({ ...mine, name })} error=${noName(mine.name)} /><${SignaturePad} key="mine" strokes=${mine.ink} onChange=${ink => setMine(m => ({ ...m, ink }))} error=${noInk(mine.ink)} /><//>`;
  }
  const sign = async () => {
    setTried(true);
    if (!theirs.name.trim() || !theirs.agreed || !isReal(theirs.ink)) return;
    const signed = { ...contract, signerName: theirs.name.trim(), signature: encodeStrokes(theirs.ink), signedDate: today, signedMinute: minute, harpistName: mine.name.trim(), harpistSignature: encodeStrokes(mine.ink) };
    if ((await act(s => signContract(s, data, signed))).done) setTurn('DONE');
  };
  return html`<${Screen} title="Please read and sign" back=${back} save=${{ label: 'Sign the agreement', run: sign }}>
    <${Clauses} clauses=${clauses} /><${SectionTitle}>Your signature<//>
    <${Field} label="Your full name" capitals="words" value=${theirs.name} onChange=${name => setTheirs({ ...theirs, name })} error=${noName(theirs.name)} />
    <label class="row"><input class="tick" type="checkbox" checked=${theirs.agreed} onChange=${e => setTheirs({ ...theirs, agreed: e.target.checked })} /><span>I’ve read this agreement, I agree to it, and I’m happy to sign it on this screen.</span></label>
    ${tried && !theirs.agreed && html`<p class="error" role="alert">Tick this if you agree</p>`}
    <${SignaturePad} key="theirs" strokes=${theirs.ink} onChange=${ink => setTheirs(t => ({ ...t, ink }))} error=${noInk(theirs.ink)} />
    <div><${Button} kind="plain" onClick=${() => (theirs.ink.length ? setLeaving(true) : setTurn('HARPIST'))}>Back to the first signature<//></div>
    ${leaving && html`<${Confirm} title="Stop signing?" yes="Stop" no="Keep signing" onClose=${() => setLeaving(false)} onYes=${() => { setLeaving(false); setTheirs({ ...theirs, ink: [] }); setTurn('HARPIST'); }}>This signature won’t be kept.<//>`}<//>`;
}

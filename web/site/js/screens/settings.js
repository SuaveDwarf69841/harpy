/* The business's details, the look of its paperwork, clients to write to, and a search over everything. */
import { Button, Choice, Empty, Field, FirstFew, FormDialog, Icon, MoneyField, NumberIn, Pair, Panel, Quiet, Row, Rows, Screen, SearchBox, SectionTitle, Switch, TimeField, html, useDraft, useEffect, useFilledIn, useHarpy, useMemo, useState } from '../ui.js';
import { asDuration, asShortDate, distinct, groupBy } from '../formats.js';
import { BOOKING_STATUSES, PAPER_STYLES, abnProblem } from '../words.js';
import { asColour, hex } from '../paper.js';
import { searchIndex } from '../sums/attention.js';
import { documentNumber, lowestNextNumber } from '../sums/billing.js';
import { samplePaper } from '../sums/documents.js';
import { QUIET_DAYS, askLater, doneWith, stopAsking, toFollowUp } from '../sums/followups.js';
import { toTellAbout } from '../sums/planning.js';
import { PickFile, shrink, tooBig } from './files.js';
import { mapsSummary } from './maps.js';
import { Pages, useLogo } from './paper-view.js';
import { InvoiceRow, MessageButtons, TellPanel, bookingString } from './parts.js';
import { StudentRow } from './people.js';
import { ExpenseRow } from './spending.js';

const LEAVE_ALERTS = [0, 15, 30, 60, 90, 120];
/** The numbers are only stored when they are changed here, because they move on by themselves. */
const NUMBERS = { INVOICE: 'nextInvoiceNumber', QUOTE: 'nextQuoteNumber' };

export function Settings() {
  const { data, finish } = useHarpy(), [draft, edit] = useDraft(() => ({ ...data.settings })), [first] = useState(data.settings), [tried, setTried] = useState(false);
  const wrong = kind => { const next = draft[NUMBERS[kind]], lowest = lowestNextNumber(data, kind); return next !== first[NUMBERS[kind]] && next < lowest ? `${documentNumber(kind, lowest - 1)} has been used, so choose ${lowest} or higher.` : ''; };
  const problem = wrong('INVOICE') || wrong('QUOTE'), text = (label, column, more) => html`<${Field} label=${label} value=${draft[column]} onChange=${v => edit({ [column]: v })} ...${more} />`;
  const save = () => {
    setTried(true);
    if (problem) return;
    // Only what was changed, so that something saved on the phone in the meantime stays.
    const changed = Object.fromEntries(Object.entries(draft).filter(([column, value]) => value !== first[column]));
    finish(s => s.put('settings', { id: 1, ...changed }), null, 'home');
  };
  const number = (label, kind) => html`<${NumberIn} label=${label} least=${1} most=${999_999} value=${draft[NUMBERS[kind]]} onChange=${n => edit({ [NUMBERS[kind]]: n })} help=${`It will be ${documentNumber(kind, draft[NUMBERS[kind]])}`} error=${wrong(kind)} />`;
  return html`<${Screen} title="Settings" save=${{ label: 'Save settings', run: save, problem: tried && problem }}>
    <${Rows}><${Row} icon="phone" title="Website and sync" detail="Connect your phone, or another computer" href="#/devices" /><//>
    <${SectionTitle}>Your business<//><${Quiet}>These details are printed on quotes and invoices.<//>
    ${text('Business or trading name', 'businessName', { capitals: 'words' })}
    ${text('ABN', 'abn', { error: abnProblem(draft.abn) })}
    <${Pair}>${text('Phone', 'phone', { type: 'tel' })}${text('Email', 'email', { type: 'email' })}<//>${text('Address', 'address', { lines: 2, capitals: 'words' })}
    <${Rows}><${Row} icon="palette" title="Look of your paperwork" detail="Logo, colour and layout for quotes, invoices and contracts" href="#/branding" /><//>
    <${SectionTitle}>Getting paid<//>
    ${text('Payment details', 'paymentDetails', { lines: 3, help: 'Account name, BSB and account number' })}
    <${NumberIn} label="Payment due after" suffix="days" most=${365} value=${draft.paymentTermDays} onChange=${paymentTermDays => edit({ paymentTermDays })} />
    <${MoneyField} label="Travel fee per km" cents=${draft.travelFeeCentsPerKm} onChange=${travelFeeCentsPerKm => edit({ travelFeeCentsPerKm })} help="Leave empty if you don’t charge for travel" />
    <${Switch} label="Registered for GST" on=${draft.gstRegistered} onChange=${on => edit({ gstRegistered: on ? 1 : 0 })} help="New invoices will show GST. Invoices you already have won’t change." />
    <${Pair}>${number('Next invoice', 'INVOICE')}${number('Next quote', 'QUOTE')}<//>
    <${Rows}><${Row} icon="mail" title="Invoice email" detail="The message that goes with an invoice" href="#/invoice-email" /><${Row} icon="packages" title="Packages and prices" detail="What you offer on each harp, and your PA" href="#/packages" /><//>
    <${SectionTitle}>New bookings start with<//>
    <${Pair}><${NumberIn} label="Travel" suffix="min" most=${1440} value=${draft.defaultTravelMinutes} onChange=${defaultTravelMinutes => edit({ defaultTravelMinutes })} /><${NumberIn} label="Setup" suffix="min" most=${1440} value=${draft.defaultSetupMinutes} onChange=${defaultSetupMinutes => edit({ defaultSetupMinutes })} /><//>
    <${Rows}><${Row} icon="place" title="Google Maps" detail=${mapsSummary(data)} href="#/maps" /><//>
    ${text('Car', 'defaultCar', { capitals: 'words', help: 'Used in the trip log, such as the make or number plate' })}${text('Packing checklist', 'packingTemplate', { lines: 8, help: 'One item per line' })}
    <${SectionTitle}>Reminders on your phone<//>
    <${Switch} label="Daily reminder" on=${draft.remindersOn} onChange=${on => edit({ remindersOn: on ? 1 : 0 })} help="Tomorrow’s bookings, packing, unpaid balances and harp care" />
    ${draft.remindersOn > 0 && html`<${TimeField} label="Remind me at" minute=${draft.reminderMinute} onChange=${reminderMinute => edit({ reminderMinute })} />`}
    <${Choice} label="Time to leave alert" value=${draft.leaveAlertMinutes} choices=${distinct([...LEAVE_ALERTS, draft.leaveAlertMinutes]).map(m => [m, m ? `${asDuration(m)} before` : 'Off'])} onChange=${leaveAlertMinutes => edit({ leaveAlertMinutes })} />
    <${Rows}><${Row} icon="mail" title="Follow-ups with clients" detail="Messages before a wedding, after you’ve played, and when someone goes quiet" href="#/follow-ups" /><//>
    <${Quiet}>Backups, the app lock, the phone calendar, email and Recently deleted are in Settings in the phone app.<//><//>`;
}

// The look of the paperwork

const COLOURS = [['#17493F', 'Harp green'], ['#1E4E86', 'Blue'], ['#1F6B6B', 'Teal'], ['#7A5A12', 'Gold'], ['#A6452E', 'Terracotta'], ['#8E2F45', 'Burgundy'], ['#9A3F72', 'Rose'], ['#5D4A8A', 'Violet'], ['#3A4652', 'Charcoal']].map(([c, name]) => [asColour(c), name]);
export function Branding() {
  const { data, today, sync, finish } = useHarpy(), [draft, edit] = useDraft(() => ({ ...data.branding }), data.branding), [first] = useState(data.branding), logo = useLogo(draft.logoFile), [ofLogo, setOfLogo] = useState([]), [busy, setBusy] = useState(false), [problem, setProblem] = useState('');
  useEffect(() => { let left = false; if (logo) coloursOf(logo.url).then(c => !left && setOfLogo(c)); else setOfLogo([]); return () => { left = true; }; }, [logo?.url]);
  const pick = async file => {
    setProblem(tooBig(file));
    if (tooBig(file)) return;
    setBusy(true);
    try {
      const kept = await shrink(file, 900, 'image/png');
      if (kept) edit({ logoFile: await sync.addFile('brand', 'logo', 'png', kept) }); else setProblem('That picture can’t be opened. Try a PNG or JPEG.');
    } finally { setBusy(false); }
  };
  const save = () => finish(s => s.put('branding', { id: 1, ...Object.fromEntries(['style', 'colour', 'logoFile'].filter(c => draft[c] !== first[c]).map(c => [c, draft[c]])), tagline: draft.tagline.trim() }), null, 'settings');
  const swatch = ([colour, name]) => html`<button type="button" role="radio" aria-checked=${colour === draft.colour} aria-label=${name} title=${name} style=${`background: ${hex(colour)}`} onClick=${() => edit({ colour })}>${colour === draft.colour && html`<${Icon} name="check" />`}</button>`;
  return html`<${Screen} title="Look of your paperwork" back="settings" save=${{ label: 'Save this look', run: save }}>
    <p>Quotes, invoices and contracts all use this look.</p>
    <div class="looks" role="radiogroup" aria-label="Layout">${Object.entries(PAPER_STYLES).map(([style, name]) => html`<button type="button" role="radio" aria-checked=${style === draft.style} aria-label=${name} onClick=${() => edit({ style })}><${Pages} few=${1} logo=${logo} paper=${samplePaper(data, { ...draft, style }, today)} />${name}</button>`)}</div>
    <${SectionTitle}>Logo<//>${logo && html`<img class="logo" src=${logo.url} alt="Your logo" />`}
    <${PickFile} label=${draft.logoFile ? 'Choose another' : 'Add your logo'} accept="image/*" busy=${busy} hint="A PNG or JPEG. You can also drop it here." onFile=${pick} />
    ${draft.logoFile && html`<div><${Button} kind="plain" onClick=${() => edit({ logoFile: null })}>Remove logo<//></div>`}${problem && html`<p class="error" role="alert">${problem}</p>`}
    <${SectionTitle}>Colour<//><div class="swatches" role="radiogroup" aria-label="Colour">${COLOURS.map(swatch)}</div>
    ${ofLogo.length > 0 && html`<div class="tags"><small>From your logo</small><div class="swatches" role="radiogroup" aria-label="Colours from your logo">${ofLogo.map((c, i) => swatch([c, `Logo colour ${i + 1}`]))}</div></div>`}
    <${SectionTitle}>Line under your name<//><${Field} label="Tagline" value=${draft.tagline} onChange=${tagline => edit({ tagline })} help="Such as “Harp for weddings and events”" /><//>`;
}
/** The two strongest colours in a logo, darkened until white can be read on them. The same sums as feature/paper/Logo.kt. */
async function coloursOf(url) {
  const img = new Image();
  img.src = url;
  try { await img.decode(); } catch { return []; }
  const canvas = document.createElement('canvas'), ctx = canvas.getContext('2d', { willReadFrequently: true }), hues = new Map();
  canvas.width = canvas.height = 48;
  ctx.drawImage(img, 0, 0, 48, 48);
  const { data: dots } = ctx.getImageData(0, 0, 48, 48);
  for (let i = 0; i < dots.length; i += 4) {
    const [r, g, b, a] = dots.slice(i, i + 4), high = Math.max(r, g, b), low = Math.min(r, g, b), strength = high ? (high - low) / high : 0;
    if (a <= 128 || strength < 0.25 || high / 255 < 0.15) continue;
    const span = high - low, turn = high === r ? ((g - b) / span + 6) % 6 : high === g ? (b - r) / span + 2 : (r - g) / span + 4, key = Math.trunc((turn * 60) / 15);
    const of = hues.get(key) ?? hues.set(key, { weight: 0, n: 0, r: 0, g: 0, b: 0 }).get(key);
    of.weight += strength; of.n++; of.r += r; of.g += g; of.b += b;
  }
  const found = [...hues.values()].sort((x, y) => y.weight - x.weight).slice(0, 2).map(h => readable([h.r / h.n, h.g / h.n, h.b / h.n]));
  return distinct(found);
}
function readable(rgb) {
  const part = v => { const c = v / 255; return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4; }, light = ([r, g, b]) => 0.2126 * part(r) + 0.7152 * part(g) + 0.0722 * part(b);
  let now = rgb;
  for (let by = 0; by <= 1 && 1.05 / (light(now) + 0.05) < 4.5; by += 0.03) now = rgb.map(v => v * (1 - by));
  return asColour(`#${now.map(v => Math.round(v).toString(16).padStart(2, '0')).join('')}`);
}

// Clients to write to

const HEADINGS = { ENQUIRY: 'Gone quiet', QUOTE: 'Gone quiet', THANKS: 'Say thank you', ANNIVERSARY: 'Anniversaries', DETAILS: 'Coming up soon' };
/** Each with a message that is ready to change and send. */
export function FollowUps() {
  const { data, today, act } = useHarpy(), items = toFollowUp(data, today), changes = toTellAbout(data, today), [choosing, setChoosing] = useState(false);
  const answer = row => act(s => s.put('follow_ups', row));
  const buttons = item => {
    const done = [item.kind === 'ANNIVERSARY' ? 'Done for this year' : 'Done', doneWith(item)], stop = ['Stop asking', stopAsking(item)], later = [item.kind === 'DETAILS' ? 'Ask again tomorrow' : 'Ask again in a week', askLater(item, today)];
    return { ENQUIRY: [stop, ['Ask again in a week', doneWith(item)]], QUOTE: [stop, ['Ask again in a week', doneWith(item)]], THANKS: [later, done], DETAILS: [later, done], ANNIVERSARY: [stop, done] }[item.kind];
  };
  return html`<${Screen} title="Follow-ups" back="home">
    ${!items.length && !changes.length ? html`<${Empty} title="No one to write to">Harpy suggests a message when you move or cancel a booking, when an enquiry or quote goes quiet, a week before a wedding, after you’ve played, and before a wedding anniversary.<//>` : html`<p>Each message is written for you to check and change before you send it.</p>`}
    ${changes.length > 0 && html`<${SectionTitle}>Changes to pass on<//>${changes.map(c => html`<${TellPanel} key=${c.client.id} item=${c} href=${c.changes.length === 1 ? `#/booking/${c.changes[0].booking.id}` : `#/client/${c.client.id}`} />`)}`}
    ${[...groupBy(items, i => HEADINGS[i.kind])].map(([heading, of]) => html`<${SectionTitle}>${heading}<//>${of.map(item => html`<${Panel} key=${`${item.kind}${item.recordId}`}><a href=${`#/${item.kind === 'QUOTE' ? 'invoice' : 'booking'}/${item.recordId}`}><b>${item.title}</b><${Quiet}>${item.detail}<//></a>
      <p class="words-only letter">${item.message}</p><${MessageButtons} client=${data.client(item.clientId)} subject=${item.subject} message=${item.message} />
      <div class="buttons-row end">${buttons(item).map(([label, row]) => html`<${Button} kind="plain" onClick=${() => answer(row)}>${label}<//>`)}</div><//>`)}`)}
    <div><${Button} kind="plain" onClick=${() => setChoosing(true)}>Choose what Harpy suggests<//></div>
    ${choosing && html`<${WhatToSuggest} onClose=${() => setChoosing(false)} />`}<//>`;
}
function WhatToSuggest({ onClose }) {
  const { data, act } = useHarpy(), [choices, edit] = useFilledIn(() => { const { followQuiet, followThanks, followAnniversaries, followDetails, reviewLink } = data.settings; return { followQuiet, followThanks, followAnniversaries, followDetails, reviewLink }; }, data.settings);
  const choose = (column, label, help) => html`<${Switch} label=${label} help=${help} on=${choices[column]} onChange=${on => edit({ [column]: on ? 1 : 0 })} />`;
  return html`<${FormDialog} title="What Harpy suggests" onClose=${onClose} onSave=${() => { onClose(); act(s => s.put('settings', { id: 1, ...choices, reviewLink: choices.reviewLink.trim() })); }}><p>Harpy always offers a message when you move or cancel a confirmed booking.</p>
    ${choose('followQuiet', 'Quiet enquiries and quotes', `After ${QUIET_DAYS} days with no answer`)}${choose('followDetails', 'Checking the details', 'From a week before a wedding or event. Lessons and funerals are left out.')}${choose('followThanks', 'Thank-you messages', 'Two days after you’ve played. Lessons and funerals are left out.')}
    ${choices.followThanks > 0 && html`<${Field} label="Review link" type="url" value=${choices.reviewLink} onChange=${reviewLink => edit({ reviewLink })} help="Where clients can leave a review. It goes in the thank-you message." />`}${choose('followAnniversaries', 'Wedding anniversaries', 'From a week before')}<//>`;
}

// Search

let typed = '';
/** Looks through every kind of record at once, for when all that is remembered is a venue or part of a name. */
export function Search() {
  const { data, today } = useHarpy(), [text, setText] = useState(typed), find = useMemo(() => searchIndex(data, today), [data, today]), found = useMemo(() => find(text), [find, text]);
  const booking = b => { const plain = b.status === 'CONFIRMED' || b.status === 'COMPLETED'; return html`<${Row} key=${b.id} title=${data.titleOf(b)} detail=${b.venue} trailing=${asShortDate(b.date, today)} under=${!plain && BOOKING_STATUSES[b.status]} string=${bookingString(b)} open=${b.status === 'ENQUIRY'} href=${`#/booking/${b.id}`} />`; };
  const groups = found && [
    ['Clients', found.clients, c => html`<${Row} key=${c.id} title=${c.name} detail=${c.phone.trim() || c.email} href=${`#/client/${c.id}`} />`], ['Students', found.students, s => html`<${StudentRow} key=${s.id} student=${s} />`], ['Bookings', found.bookings, booking],
    ['Quotes and invoices', found.invoices, s => html`<${InvoiceRow} key=${s.invoice.id} invoice=${s.invoice} detail=${data.client(s.invoice.clientId)?.name} />`], ['Songs', found.songs, s => html`<${Row} key=${s.id} title=${s.title} detail=${s.composer} href=${`#/song/${s.id}`} />`], ['Expenses', found.expenses, e => html`<${ExpenseRow} key=${e.id} expense=${e} />`],
  ].filter(([, list]) => list.length);
  return html`<${Screen} title="Search"><${SearchBox} autofocus hint="Names, venues, songs, amounts" value=${text} onChange=${t => { typed = t; setText(t); }} />
    ${!text.trim() ? html`<${Quiet}>Finds clients, students, bookings, quotes, invoices, songs and expenses. You can use several words, such as a venue and a month.<//>`
      : groups && !groups.length ? html`<${Empty} title="Nothing found">Try fewer words, or part of a word.<//>`
        : groups?.map(([title, list, row]) => html`<div key=${`${title} ${text}`} class="found"><${SectionTitle}>${title}<//><${FirstFew} items=${list} more=${`Show all ${list.length}`}>${row}<//></div>`)}<//>`;
}

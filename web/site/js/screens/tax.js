/* The year's figures for the tax return, activity statements, GST, and what to tidy up before the year is locked. */
import { Button, Choice, Confirm, Empty, Fact, FormDialog, Icon, IconButton, MoneyField, NumberIn, Panel, QuickActions, Quiet, Row, Rows, Screen, SectionTitle, Switch, cx, html, useFilledIn, useHarpy, useMemo, useState } from '../ui.js';
import { asDuration, asLongDate, asMoney, asShortDate, asWholeDollars, count, dateOf, distinct, inYear, sorted, sum, yearEnd, yearLabel, yearOf } from '../formats.js';
import { DEPRECIATION, equipmentKindName } from '../words.js';
import { deductibleCents } from '../sums/expenses.js';
import { GST_THRESHOLD_CENTS, RETURN_FORM_YEAR, atoCarRate, atoHomeRate, basQuarters, describeCar, detailsFor, firstSaleText, gstTurnover, isLocked, lockYear, returnLines, setAside, setAsideFrom, taxYear, taxYears, yearChecks } from '../sums/tax.js';
import { Missing } from './missing.js';
import { printThis } from './paper-view.js';

/** From July to October people are doing last year's return, so start there if it has records. */
export function startingYear(years, today) {
  const current = yearOf(today), { month } = dateOf(today);
  return month >= 7 && month <= 10 && years.includes(current - 1) ? current - 1 : current;
}
let chosen = null;
const Note = ({ children, tone }) => html`<p class=${cx('note', tone)}>${children}</p>`;
const ADDED_UP = 'Harpy adds up your records. Your accountant decides what you can claim.';

export function Tax() {
  const { data, today, minute } = useHarpy(), years = useMemo(() => taxYears(data, today), [data, today]), [year, setYear] = useState(() => chosen ?? startingYear(years, today));
  const tax = useMemo(() => taxYear(data, year), [data, year]), statements = useMemo(() => basQuarters(data, year, today), [data, year, today]), turnover = useMemo(() => gstTurnover(data, today), [data, today]);
  const now = yearOf(today) === year, warned = turnover && turnover.level !== 'CLEAR', left = yearChecks(data, year, today, minute).filter(c => c.state === 'TO_DO').length, locked = isLocked(data, year);
  const links = html`<${QuickActions} actions=${[{ label: 'Other income', icon: 'income', href: `#/other-income?year=${year}` }, { label: 'Home hours', icon: 'hours', href: `#/home-hours?year=${year}` }, { label: 'Equipment', icon: 'packages', href: '#/equipment' }]} />`;
  return html`<${Screen} title="Tax" actions=${!tax.isEmpty && html`<${IconButton} icon="print" label="Print or save this year" onClick=${() => printThis(html`<${Summary} data=${data} tax=${tax} statements=${statements} today=${today} />`, `Tax summary ${yearLabel(year)}`, true)} />`}>
    <${Choice} label="Financial year" value=${year} choices=${distinct([...years, year]).map(y => [y, y === yearOf(today) ? `${yearLabel(y)}, so far` : yearLabel(y)])} onChange=${y => { chosen = y; setYear(y); }} />
    ${tax.isEmpty ? html`<${Empty} title=${`Nothing recorded for ${yearLabel(year)}`} action=${{ label: 'Add expense', href: '#/expense/new' }}>Payments you receive, expenses and trips are added up here for tax time.<//>${links}`
      : html`${now && html`<${SetAside} />`}
        <${Rows}><${Row} title="Year-end checklist" detail=${locked ? `${yearLabel(year)} is locked` : !left ? 'Nothing left to do' : `${count(left, 'thing to do', 'things to do')}${now ? ' so far' : ' before you send it'}`} string=${left && !locked ? 'warning' : 'good'} href=${`#/year-checklist/${year}`} /><//>
        <${YearResult} tax=${tax} />${links}
        <${Quiet}>To send your accountant everything in one file, with the receipts and a spreadsheet, use “Send to accountant” on the Tax page of the phone app.<//>
        ${warned && html`<${GstTracker} turnover=${turnover} />`}
        <${Statements} key=${year} statements=${statements} />
        ${tax.expenses.length > 0 && html`<${SectionTitle} action=${html`<${Button} kind="plain" href=${`#/expenses?year=${year}`}>Expenses<//>`}>Running costs<//><${Panel}><${Costs} tax=${tax} /><//>`}
        <${Equipment} tax=${tax} /><${CarTravel} key=${`car${year}`} tax=${tax} /><${HoursAtHome} key=${`home${year}`} tax=${tax} /><${OnTheReturn} tax=${tax} />`}
    ${turnover && !(warned && !tax.isEmpty) && html`<${GstTracker} turnover=${turnover} />`}
    <${Quiet}>${ADDED_UP}<//><//>`;
}
const YearResult = ({ tax }) => html`<${Panel}>${tax.sources.map(s => html`<${Fact} label=${s.source} value=${asMoney(s.netCents)} />`)}
  ${tax.equipmentIncomeCents !== 0 && html`<${Fact} label="Equipment sold" value=${asMoney(tax.equipmentIncomeCents)} />`}
  <${Fact} strong label=${tax.hasGst ? 'Income, without GST' : 'Income received'} value=${asMoney(tax.incomeCents + tax.equipmentIncomeCents)} />
  <${Fact} label="Running costs" value=${asMoney(-tax.expensesCents)} /><${Fact} label="Car travel" value=${asMoney(-tax.carCents)} />
  ${tax.homeCents !== 0 && html`<${Fact} label="Hours at home" value=${asMoney(-tax.homeCents)} />`}${tax.equipmentCents !== 0 && html`<${Fact} label="Harps and equipment" value=${asMoney(-tax.equipmentCents)} />`}
  <${Fact} strong label="Income less costs" value=${asMoney(tax.profitCents)} /><//>`;
const Costs = ({ tax }) => html`${tax.categories.map(c => html`<${Fact} label=${c.name} value=${asMoney(c.netCents)} />`)}<${Fact} strong label="Total" value=${asMoney(tax.expensesCents)} />
  ${tax.coveredExpenses.length > 0 && html`<${Note} tone="warning">${asMoney(sum(tax.coveredExpenses, deductibleCents))} of phone and internet isn’t in this total, because the hourly rate for working at home already covers it.<//>`}
  <${Note}>${tax.gstPaidCents === 0 ? 'The business-use part of each expense.' : 'The business-use part of each expense, less GST you can claim.'}<//>`;

/** The number to look at when money comes in: how much of it isn't really yours. */
function SetAside() {
  const { data, today } = useHarpy(), [asking, setAsking] = useState(false), aside = useMemo(() => setAside(data, today), [data, today]), details = detailsFor(data, aside.year), registered = data.settings.gstRegistered;
  const [last] = sorted(data.payments.filter(p => p.amountCents > 0 && p.creditInvoiceId === null && p.date <= today), p => -p.date), share = last ? setAsideFrom(data, last, today)?.totalCents ?? 0 : 0;
  const next = aside.nextPercent === 0 ? `You haven’t earned enough this year to owe income tax yet.${registered ? ' Keep the GST from each payment.' : ''}` : registered ? `From your next payment, keep the GST and about ${aside.nextPercent}% of the rest.` : `Keep about ${aside.nextPercent}% of your next payment.`;
  return html`<div class="aside"><h2>Keep aside for tax</h2><b class="much">${aside.totalCents >= 100 ? `About ${asWholeDollars(aside.totalCents)}` : aside.alreadyPaidCents > 0 ? 'Nothing more yet' : 'Nothing yet'}</b><p>${next}</p>
      ${share >= 100 && html`<p>About ${asWholeDollars(share)} of the ${asMoney(last.amountCents)} you got on ${asLongDate(last.date)} is for tax.</p>`}<hr />
      ${aside.incomeTaxCents > 0 && html`<${Fact} label="Income tax and Medicare so far" value=${asWholeDollars(aside.incomeTaxCents)} />`}${aside.alreadyPaidCents > 0 && html`<${Fact} label="Instalments you’ve paid" value=${asWholeDollars(-aside.alreadyPaidCents)} />`}
      ${aside.gstCents !== 0 && html`<${Fact} label=${aside.gstCents > 0 ? 'GST not yet due' : 'GST refund to come'} value=${asWholeDollars(aside.gstCents)} />`}
      <${Note}>An estimate from this year’s profit${!aside.hasRates && ', using the rates for the closest year Harpy has'}. It leaves out study loans${aside.mayMissSales && ', and anything you’ve earned that isn’t in Harpy yet'}.<//>
      <div class="buttons-row end"><${Button} kind="plain" onClick=${() => setAsking(true)}>${details.otherIncomeCents || details.taxPaidCents ? 'Change' : 'Add'} wages or instalments<//></div></div>
    ${asking && html`<${WagesDialog} year=${aside.year} onClose=${() => setAsking(false)} />`}`;
}
function WagesDialog({ year, onClose }) {
  const { data, act } = useHarpy(), [draft, edit] = useFilledIn(() => detailsFor(data, year), true);
  return html`<${FormDialog} title=${`Your ${yearLabel(year)} tax`} onClose=${onClose} onSave=${() => { onClose(); act(s => s.put('tax_years', draft)); }}><p>Income from outside your harp business decides which tax rate your harp income falls into.</p>
    <${MoneyField} label="Wages and other income" cents=${draft.otherIncomeCents} onChange=${otherIncomeCents => edit({ otherIncomeCents })} help="Before tax, for the whole year" />
    <${MoneyField} label="Tax instalments paid" cents=${draft.taxPaidCents} onChange=${taxPaidCents => edit({ taxPaidCents })} help="PAYG instalments for this year, if the ATO asks you for them" /><//>`;
}

/** One card for each quarter, with the figures for its boxes under it. The one to lodge next starts open. */
function Statements({ statements }) {
  const { today } = useHarpy(), next = statements.findLast(b => b.quarter.dueDay >= today) ?? statements[0];
  if (!statements.length) return null;
  return html`<${SectionTitle}>Activity statements (BAS)<//>${statements.map(b => html`<details class="panel bas" key=${b.quarter.number} open=${b === next}><summary><span class="words"><b>${b.quarter.label}</b><small>${dueText(b.quarter, today)}</small></span><span class="words end"><b>${asWholeDollars(Math.abs(b.toPay * 100))}</b><small>${b.toPay < 0 ? 'refund' : 'to pay'}</small></span><${Icon} name="down" /></summary><${Boxes} bas=${b} /></details>`)}
    <${Note}>On a cash basis, in whole dollars with the cents left off, the way the form asks for them. G1 includes GST. If the ATO asks for a PAYG instalment on the same statement, add that yourself. Harpy doesn’t know what you’ve lodged.<//>`;
}
const Boxes = ({ bas }) => html`<div><${Fact} label="G1  Total sales" value=${asWholeDollars(bas.g1 * 100)} /><${Fact} label="1A  GST on sales" value=${asWholeDollars(bas.a1 * 100)} /><${Fact} label="1B  GST on purchases" value=${asWholeDollars(bas.b1 * 100)} /></div>`;
const dueText = (q, today) => (today >= q.firstDay && today <= q.lastDay ? `So far. Due ${asShortDate(q.dueDay, today)}` : `${q.dueDay >= today ? 'Due' : 'Was due'} ${asShortDate(q.dueDay, today)}`);

/** What can be claimed this year for harps and other gear. */
function Equipment({ tax }) {
  const { act } = useHarpy(), gear = tax.depreciation, items = shownGear(tax);
  if (!items.length) return null;
  return html`<${SectionTitle} action=${html`<${Button} kind="plain" href="#/equipment">Equipment<//>`}>Harps and equipment<//>
    <${Panel}>${items.map(i => html`<${Gear} key=${i.item.id} claim=${i} year=${tax.year} />`)}<${Fact} strong label=${`Claim for ${yearLabel(tax.year)}`} value=${asMoney(gear.claimCents)} />
      <${Choice} label="Worked out with" value=${gear.rules} choices=${DEPRECIATION} onChange=${depreciation => act(s => s.put('settings', { id: 1, depreciation }))} />
      <${Note}>${RULES[gear.rules]} It is an estimate, so ask your accountant which rules you use.<//><//>`;
}
/** Something written off in full years ago has nothing more to say. */
const shownGear = tax => tax.depreciation.items.filter(i => i.claimCents || i.incomeCents || i.closingCents || i.missing);
const RULES = {
  SMALL_BUSINESS: 'Anything under $20,000 is claimed in full in the first year. Dearer things share a pool, claimed at 15% in their first year and 30% after that.',
  DIMINISHING: 'Each thing is claimed over its effective life, with more in the early years.', PRIME_COST: 'Each thing is claimed over its effective life, in equal parts.',
};
const gearName = item => item.name.trim() || equipmentKindName(item);
function Gear({ claim, year, print }) {
  const { item, missing } = claim, begun = item.businessFrom !== null && item.boughtDate !== null && item.businessFrom > item.boughtDate && item.lastValueCents === null;
  const ask = missing === 'LAST_VALUE' ? 'You used this before July 2023. Add the value left on your last tax return, or $0 if it was claimed in full.'
    : begun ? 'You used this privately first, so only what was left when the business began using it can be claimed. Harpy needs its effective life, in years, to work that out.' : 'These rules need its effective life, in years. The ATO publishes a list, or your accountant can tell you.';
  const outcome = item.soldDate !== null && yearOf(item.soldDate) < year ? (claim.claimCents < 0 ? 'Sold earlier, for more than its part of the pool. The difference comes off your claims until it’s used up.' : 'Sold earlier. The rest of its part of the pool is still being claimed.')
    : claim.incomeCents > 0 ? `Sold, which adds ${asMoney(claim.incomeCents)} to your income.` : claim.soldForCents > 0 ? `Sold for ${asMoney(claim.soldForCents)}.` : claim.closingCents > 0 ? `${asMoney(claim.closingCents)} left to claim in later years.` : claim.claimCents > 0 ? 'Claimed in full.' : '';
  return html`<div><${Fact} label=${gearName(item)} value=${missing ? 'Not claimed' : asMoney(claim.claimCents)} />${missing ? html`<${Note} tone="warning">${ask}<//>${!print && html`<${Button} kind="plain" href=${`#/equipment/${item.id}/edit`}>${missing === 'LIFE' ? 'Add effective life' : 'Add value left'}<//>`}` : outcome && html`<${Note}>${outcome}<//>`}</div>`;
}

function CarTravel({ tax }) {
  const { act } = useHarpy(), { year } = tax;
  return html`<${SectionTitle} action=${html`<${Button} kind="plain" href=${`#/trips?year=${year}`}>Trips<//>`}>Car travel<//><${Panel}>${!tax.cars.length && html`<${Note}>No trips logged for ${yearLabel(year)}.<//>`}<${Cars} tax=${tax} />
    <${Rate} year=${year} rate=${tax.carRate} usual=${atoCarRate(year)} per="km" onSave=${cents => act(s => s.put('km_rates', { financialYear: year, cents }))} onForget=${() => act(s => s.remove('km_rates', String(year)))} /><//>`;
}
const Cars = ({ tax }) => tax.cars.map(c => html`<${Fact} label=${describeCar(c)} value=${asMoney(c.claimCents)} />${c.overCap && html`<${Note}>You can claim up to 5,000 km for each car this way. A logbook may let you claim more.<//>`}`);
function HoursAtHome({ tax }) {
  const { data, act } = useHarpy(), { home, year } = tax, details = detailsFor(data, year), save = more => act(s => s.put('tax_years', { ...details, ...more }));
  if (!home.minutes) return null;
  return html`<${SectionTitle} action=${html`<${Button} kind="plain" href=${`#/home-hours?year=${year}`}>Hours<//>`}>Hours at home<//><${Panel}><${Fact} label=${`${asDuration(home.minutes)} at ${home.rate.cents}c an hour`} value=${asMoney(home.claimCents)} />
    <${Switch} label="Claim the hourly rate" on=${home.isClaimed} onChange=${on => save({ claimHomeHours: on ? 1 : 0 })} help="Turn this off if your accountant works out your home costs from the real bills instead." />
    ${home.isClaimed && html`<${Note}>The rate covers power, internet, phone, stationery and ink, so none of those can be claimed as well. Harpy leaves out your phone and internet expenses. Stationery and ink you have to leave out yourself. Keep one bill for each kind.<//>
      <${Rate} year=${year} rate=${home.rate} usual=${atoHomeRate(year)} per="hour" onSave=${homeRateCents => save({ homeRateCents })} onForget=${() => save({ homeRateCents: null })} />`}<//>`;
}
/** An ATO rate for the year, with a way to type in another. [per] is what it is paid for. */
function Rate({ year, rate, usual, per, onSave, onForget }) {
  const [cents, setCents] = useState(null), close = () => setCents(null);
  return html`${!rate.confirmed && html`<${Note} tone="warning">Harpy doesn’t have the ${yearLabel(year)} rate, so this is the closest year’s. Check the ATO’s rate and change it here.<//>`}
    <div class="buttons-row"><${Note}>${rate.isOwn ? 'Your' : 'ATO'} rate: ${rate.cents}c per ${per}<//><${Button} kind="plain" onClick=${() => setCents(rate.cents)}>Change rate<//></div>
    ${cents !== null && html`<${FormDialog} title=${`Rate for ${yearLabel(year)}`} save="Save rate" canSave=${cents > 0} onClose=${close} onSave=${() => { close(); onSave(cents); }}><${NumberIn} label="Rate" suffix=${`c per ${per}`} most=${500} value=${cents} onChange=${setCents} help="The ATO sets one rate for each financial year." />
      ${rate.isOwn && html`<div><${Button} kind="plain" onClick=${() => { close(); onForget(); }}>Use ${usual.cents}c again<//></div>`}<//>`}`;
}

/** The figures again, under the names on the ATO's form. */
function OnTheReturn({ tax }) {
  const [open, setOpen] = useState(false);
  return html`<${SectionTitle} action=${html`<${Button} kind="plain" onClick=${() => setOpen(!open)}>${open ? 'Hide' : 'Show'}<//>`}>On the tax return<//>${open ? html`<${Panel}><${ReturnLines} tax=${tax} /><//><${Note}>${FORM_NOTE}<//>` : html`<${Note}>Your totals under the names the ATO’s form uses.<//>`}`;
}
const FORM_NOTE = `Item P8 of the Business and professional items schedule. The letters are from the ${RETURN_FORM_YEAR} form and can change, so go by the names.`;
function ReturnLines({ tax }) {
  const lines = returnLines(tax);
  return html`${[...lines.income, ...lines.costs].map(l => html`<div><${Fact} strong label=${`${l.letter}  ${l.name}`} value=${asMoney(l.cents)} />${(l.parts.length > 1 || (l.parts[0] && l.parts[0].label !== l.name)) && html`<${Note}>${l.parts.map(p => `${p.label}: ${asMoney(p.cents)}`).join('\n')}<//>`}${l.note && html`<${Note}>${l.note}<//>`}</div>`)}<${Fact} strong label="Income less costs" value=${asMoney(lines.resultCents)} />`;
}

function GstTracker({ turnover: t }) {
  const { today } = useHarpy(), tone = { CLEAR: '', NEAR: 'warning', REACHED: 'error' }[t.level], limit = '$75,000';
  const advice = t.level === 'NEAR' ? `You’re ${asMoney(GST_THRESHOLD_CENTS - t.highestCents)} away. Once either total reaches ${limit}, you have 21 days to register.`
    : t.level === 'REACHED' && `${t.reachedOn === null ? `Your booked work reaches ${limit} over 12 months. That counts too, so register within 21 days.` : t.registerBy < today ? `Your sales reached ${limit} on ${asLongDate(t.reachedOn)}. The 21 days to register ended on ${asLongDate(t.registerBy)}, so talk to your accountant now.` : `Your sales reached ${limit} on ${asLongDate(t.reachedOn)}. Register by ${asLongDate(t.registerBy)}.`} Then turn on GST in Settings.`;
  const bar = (label, cents) => html`<div><${Fact} label=${label} value=${asMoney(cents)} /><progress class=${tone && 'over'} max=${GST_THRESHOLD_CENTS} value=${Math.max(0, cents)} aria-label=${label}></progress></div>`;
  return html`<${SectionTitle}>GST registration<//><${Panel}><b class=${tone}>${{ CLEAR: `Below the ${limit} limit`, NEAR: `Getting close to the ${limit} limit`, REACHED: 'You need to register for GST' }[t.level]}</b>${advice && html`<p>${advice}</p>`}
    ${bar('Past 12 months', t.pastCents)}${bar('Next 12 months, booked so far', t.bookedCents)}<${Note}>Both totals include this month. They count work by the day you do it, not the day you’re paid, so they differ from your income above.<//>
    ${t.startsOn !== null && html`<${Note}>${firstSaleText(t.startsOn)} If you had any before that, add them under Tips and other income, or these totals will be too low.<//>`}<//>`;
}

/** The year on paper. */
const Summary = ({ data, tax, statements, today }) => { const gear = shownGear(tax); return html`<h1>Tax summary ${yearLabel(tax.year)}</h1><p>${[data.settings.businessName, data.settings.abn.trim() && `ABN ${data.settings.abn}`].filter(Boolean).join(', ')}</p>
  ${inYear(today, tax.year) && html`<p>The year isn’t over. These are the records up to ${asLongDate(today)}.</p>`}<${YearResult} tax=${tax} />
  ${tax.expenses.length > 0 && html`<h2>Running costs</h2><${Costs} tax=${tax} />`}${tax.cars.length > 0 && html`<h2>Car travel</h2><${Cars} tax=${tax} />`}
  ${tax.home.minutes > 0 && html`<h2>Hours at home</h2><${Fact} label=${`${asDuration(tax.home.minutes)} at ${tax.home.rate.cents}c an hour${tax.home.isClaimed ? '' : ', not claimed'}`} value=${asMoney(tax.home.claimCents)} />`}
  ${gear.length > 0 && html`<h2>Harps and equipment</h2>${gear.map(i => html`<${Gear} print claim=${i} year=${tax.year} />`)}`}
  <h2>On the tax return</h2><${ReturnLines} tax=${tax} /><${Note}>${FORM_NOTE}<//>
  ${statements.length > 0 && html`<h2>Activity statements (BAS)</h2>${[...statements].reverse().map(b => html`<h3>${b.quarter.label}</h3><${Boxes} bas=${b} />`)}`}
  <p>Prepared with Harpy on ${asLongDate(today)} from the business’s own records. It is not tax advice.</p>`; };

const MARKS = { DONE: ['check', 'good', 'Done'], TO_DO: ['warning', 'warning', 'To do'], NOTE: ['info', 'quiet', 'Note'] };
/** What to tidy up before the year goes to the accountant, and locking it afterwards. */
export function YearChecklist({ year: text }) {
  const { data, today, minute, act } = useHarpy(), [asking, setAsking] = useState(false), year = Number(text);
  if (!Number.isInteger(year) || year < 2000 || year > 2100) return html`<${Missing} />`;
  const checks = yearChecks(data, year, today, minute), locked = isLocked(data, year), over = today > yearEnd(year), name = yearLabel(year), left = checks.filter(c => c.state === 'TO_DO').length;
  const lock = () => { setAsking(false); const { kmRate, details } = lockYear(data, year); act(s => { if (kmRate) s.put('km_rates', kmRate); s.put('tax_years', details); }, `${name} is locked`); };
  return html`<${Screen} title=${`Checklist for ${name}`} back="tax">
    <p>${locked ? 'This year is locked, so its figures can’t change.' : over ? 'Go down the list, send it to your accountant, then lock the year.' : `The year runs until ${asLongDate(yearEnd(year))}. Keeping up with these now saves a scramble later.`}</p>
    <${Rows}>${checks.map(c => { const [icon, tone, words] = MARKS[c.state]; return html`<a class="row" href=${`#/${c.route}`}><${Icon} name=${icon} class=${tone} label=${words} /><span class="words"><b>${c.title}</b><span>${c.detail}</span></span><${Icon} name="right" class="go" /></a>`; })}<//>
    <${Quiet}>The phone app’s checklist also looks at your bank statement and your backup.<//>
    <${SectionTitle}>${locked ? 'Locked' : 'Lock the year'}<//>
    <${Panel}><p>${locked ? `Payments, expenses, trips and hours from ${name} can’t be added, changed or deleted. If your accountant finds a mistake, unlock it, fix it and lock it again.` : over ? `Once your return is lodged, lock ${name} so that nothing in it changes by accident. You can unlock it again.` : `You can lock ${name} once it’s over, so that nothing in it changes after your return is lodged.`}</p>
      ${(over || locked) && html`<div><${Button} icon=${locked ? 'unlock' : 'lock'} onClick=${() => (locked ? act(s => s.put('tax_years', { ...detailsFor(data, year), locked: 0 }), `${name} is unlocked`) : setAsking(true))}>${locked ? 'Unlock' : 'Lock'} ${name}<//></div>`}<//>
    ${asking && html`<${Confirm} title=${`Lock ${name}?`} yes="Lock it" onClose=${() => setAsking(false)} onYes=${lock}>${left ? `${count(left, 'thing on the list isn’t', 'things on the list aren’t')} done yet. ` : ''}Nothing in this year can change until you unlock it.<//>`}<//>`;
}

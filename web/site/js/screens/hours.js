/* Hours worked at home, and business income that never had an invoice. */
import { Button, Chips, Choice, DateField, DeleteButton, Empty, Fact, Field, FormDialog, MoneyField, NumberIn, OtherField, Pair, Panel, Quiet, Row, Rows, Screen, SectionTitle, Suggestions, Switch, cx, html, useDraft, useFilledIn, useHarpy, useState } from '../ui.js';
import { asDuration, asMoney, asShortDate, asTime, distinct, distinctBy, groupBy, gstIn, inYear, monday, monthLabel, shortWeekday, sorted, sum, yearLabel, yearOf } from '../formats.js';
import { HOME_WORK, OTHER_INCOME_KINDS, incomeName, ownWords, pastHomeWork, pastIncomeKinds, workName } from '../words.js';
import { hoursFromLessons, hoursIn, lessonsToCount, otherMinutesOn, usualMinutes, usualWork, yearsWith } from '../sums/expenses.js';
import { playingMinutes } from '../sums/planning.js';
import { homeClaim, isLockedDay } from '../sums/tax.js';
import { Missing } from './missing.js';
import { DELETED_NOTE } from './parts.js';
import { KEEP_RECORDS, YearField, useYear } from './spending.js';

export function HomeHours({ year: first }) {
  const { data, today, minute, act } = useHarpy(), [year, setYear] = useYear('home-hours', first), [editing, setEditing] = useState(null), [counting, setCounting] = useState(false);
  const shown = hoursIn(data, year), lessons = lessonsToCount(data, year, today, minute), claim = homeClaim(data, year);
  return html`<${Screen} title="Hours at home" back="tax" add=${{ label: 'Add hours', run: () => setEditing({ date: today, minutes: 0, notes: '', bookingId: null, ...usualWork(data) }) }}>
    <${YearField} year=${year} years=${yearsWith(data.homeHours.map(h => h.date), today)} onChange=${setYear} />
    ${shown.length > 0 && html`<${Panel}><${Fact} strong label=${`Worked at home in ${yearLabel(year)}`} value=${asDuration(claim.minutes)} />${claim.isClaimed && html`<${Fact} label=${`Claim at ${claim.rate.cents}c an hour`} value=${asMoney(claim.claimCents)} />`}
      <${Quiet}>${claim.isClaimed ? 'The rate covers power, internet, phone, stationery and ink, so none of those can be claimed as well. Keep one bill for each as proof.' : 'Kept as a record. The hourly rate is turned off for this year on the Tax tab.'}<//><//>`}
    ${lessons.length > 0 && html`<${Panel}><b>${lessons.length === 1 ? '1 lesson isn’t counted yet' : `${lessons.length} lessons aren’t counted yet`}</b><p>They have no travel in your calendar, so they were probably at home. Together they come to ${asDuration(sum(lessons, playingMinutes))}.</p>
      <div class="buttons-row end"><${Button} kind="plain" onClick=${() => setCounting(true)}>Check and add<//></div><//>`}
    ${!shown.length && html`<${Empty} title=${`No hours in ${yearLabel(year)}`}>Write down the time you teach, practise or do paperwork at home, on the day you do it. The ATO lets you claim a set rate for each hour, but only for hours recorded as you go.<//>`}
    ${[...groupBy(shown, h => monthLabel(h.date))].map(([month, list]) => html`<${SectionTitle} action=${html`<b>${asDuration(sum(list, h => h.minutes))}</b>`}>${month}<//><${Rows}>${list.map(h => { const lesson = data.booking(h.bookingId); return html`<${Row} key=${h.id} title=${lesson ? data.titleOf(lesson) : workName(h)} detail=${[asShortDate(h.date, today), h.notes].filter(t => t.trim()).join(', ')} trailing=${asDuration(h.minutes)} onClick=${() => setEditing(h)} />`; })}<//>`)}
    ${editing && html`<${HoursDialog} original=${editing} onClose=${() => setEditing(null)} />`}
    ${counting && html`<${LessonsDialog} lessons=${lessons} onClose=${() => setCounting(false)} onSave=${home => { setCounting(false); act(s => hoursFromLessons(lessons, home).forEach(h => s.put('home_hours', h))); }} />`}<//>`;
}
/** The harpist says which ones really happened at home, because the ATO only takes hours that were worked. */
function LessonsDialog({ lessons, onSave, onClose }) {
  const { data, today } = useHarpy(), [away, setAway] = useState([]);
  return html`<${FormDialog} title="Which were at home?" save="Add them" onClose=${onClose} onSave=${() => onSave(new Set(lessons.map(b => b.id).filter(b => !away.includes(b))))}>
    <${Quiet}>Untick any that were somewhere else or didn’t go ahead. If one ran longer or shorter, add it, then open it to change its time.<//>
    <${Rows}>${lessons.map(b => html`<label class="row" key=${b.id}><input class="tick" type="checkbox" checked=${!away.includes(b.id)} onChange=${e => setAway(e.target.checked ? away.filter(a => a !== b.id) : [...away, b.id])} /><span class="words"><b>${data.titleOf(b)}</b><span>${asShortDate(b.date, today)}, ${asTime(b.startMinute)}, ${asDuration(playingMinutes(b))}</span></span></label>`)}<//><//>`;
}
/** A new entry can cover several days of the same week, for practice that is the same every day. */
function HoursDialog({ original, onClose }) {
  const { data, today, act, remove } = useHarpy(), now = data.homeHours.find(h => h.id === original.id), [draft, set] = useFilledIn(() => now ?? original, now), [others, setOthers] = useState([]), [tried, setTried] = useState(false), isNew = !original.id;
  const days = sorted(distinct([...others, draft.date]), d => d), busy = d => otherMinutesOn(data, d, original.id), fullest = days.reduce((a, b) => (busy(b) > busy(a) ? b : a)), locked = days.find(d => isLockedDay(data, d)), week = monday(draft.date);
  const problem = draft.minutes <= 0 ? 'Enter how long you worked' : busy(fullest) + draft.minutes > 1440 ? `That’s more than 24 hours on ${asShortDate(fullest, today)}` : draft.date > today ? 'Add hours once you’ve worked them' : locked !== undefined ? `${yearLabel(yearOf(locked))} is locked. Unlock it on the Tax tab first, under Year-end checklist.` : '';
  const save = async () => {
    setTried(true);
    if (!problem && (await act(s => days.forEach(date => s.put('home_hours', { ...draft, date, notes: draft.notes.trim(), otherWork: ownWords(draft.work === 'OTHER', draft.otherWork) })))).done) onClose();
  };
  const choices = [...Array(7).keys()].map(i => week + i).filter(d => d !== draft.date && d <= today), amounts = usualMinutes(data, draft.work);
  return html`<${FormDialog} title=${isNew ? 'Add hours at home' : 'Edit hours'} onSave=${save} onClose=${onClose} onDelete=${!isNew && (() => { onClose(); remove(`Hours at home, ${asShortDate(original.date, today)}, ${asDuration(original.minutes)}`, s => s.remove('home_hours', original.id)); })}>
    <${Chips} label="Kind of work" value=${draft.work} choices=${HOME_WORK} onChange=${work => set({ work })} />
    ${draft.work === 'OTHER' && html`<${OtherField} label="What kind of work" value=${draft.otherWork} onChange=${otherWork => set({ otherWork })} past=${pastHomeWork(data)} otherwise=${HOME_WORK.OTHER} example="arranging music" />`}
    <${Pair}><${NumberIn} label="Hours" most=${23} value=${Math.floor(draft.minutes / 60)} onChange=${h => set({ minutes: h * 60 + (draft.minutes % 60) })} /><${NumberIn} label="Minutes" most=${59} value=${draft.minutes % 60} onChange=${m => set({ minutes: draft.minutes - (draft.minutes % 60) + m })} /><//>
    ${tried && problem && html`<p class="error" role="alert">${problem}</p>`}
    ${isNew && !draft.minutes && html`<${Suggestions} words=${amounts.map(asDuration)} onPick=${w => set({ minutes: amounts.find(m => asDuration(m) === w) })} />`}
    <${DateField} label="Day" day=${draft.date} onChange=${date => { set({ date }); setOthers([]); }} />
    ${isNew && choices.length > 0 && html`<${Quiet}>The same on other days that week<//><div class="chips">${choices.map(d => html`<button type="button" class=${cx('chip', others.includes(d) && 'on')} aria-pressed=${others.includes(d)} onClick=${() => setOthers(others.includes(d) ? others.filter(o => o !== d) : [...others, d])}>${shortWeekday(d)}</button>`)}</div>`}
    <${Field} label="Notes" value=${draft.notes} onChange=${notes => set({ notes })} /><${Quiet}>Put in the time you really worked. The ATO doesn’t accept an estimate.<//><//>`;
}

export function OtherIncome({ year: first }) {
  const { data, today, go } = useHarpy(), [year, setYear] = useYear('other-income', first), shown = data.otherIncome.filter(i => inYear(i.date, year));
  return html`<${Screen} title="Tips and other income" back="tax" add=${{ label: 'Add income', run: () => go('other-income/new') }}>
    <${YearField} year=${year} years=${yearsWith(data.otherIncome.map(i => i.date), today)} onChange=${setYear} />
    ${shown.length ? html`<${Panel}><${Fact} strong label=${`Received in ${yearLabel(year)}`} value=${asMoney(sum(shown, i => i.amountCents))} /><//>
        <${Rows}>${shown.map(i => html`<${Row} key=${i.id} title=${i.payer.trim() || incomeName(i)} detail=${[asShortDate(i.date, today), i.payer.trim() && incomeName(i)].filter(Boolean).join(', ')} trailing=${asMoney(i.amountCents)} href=${`#/other-income/${i.id}/edit`} />`)}<//>`
      : html`<${Empty} title=${`None in ${yearLabel(year)}`}>Add tips, royalties, prizes and anything else you earn from the harp without an invoice. It all counts at tax time.<//>`}<//>`;
}
/** [cents] is an amount to start with, such as a gig's ticket sales. */
export function EditOtherIncome({ id, cents }) {
  const { data, today, finish, remove } = useHarpy(), stored = data.otherIncome.find(i => i.id === id), [tried, setTried] = useState(false), latest = sorted(data.otherIncome, i => i.id).at(-1);
  const [draft, edit] = useDraft(() => ({ ...(stored ?? { date: today, amountCents: Number(cents) || 0, gstCents: 0, kind: latest?.kind ?? 'TIPS', otherKind: latest?.otherKind ?? '', payer: '', notes: '' }), withGst: stored?.gstCents > 0 }), stored);
  if (id && !stored) return html`<${Missing} />`;
  const { withGst, ...income } = draft, payers = distinctBy(data.otherIncome.filter(i => i.kind === draft.kind && i.payer.trim()).map(i => i.payer), p => p.toLowerCase()).slice(0, 3), problem = !draft.amountCents && 'Enter what you received';
  const save = () => { setTried(true); if (!problem) finish(s => s.put('other_income', { ...income, payer: draft.payer.trim(), notes: draft.notes.trim(), gstCents: withGst ? gstIn(draft.amountCents) : 0, otherKind: ownWords(draft.kind === 'OTHER', draft.otherKind) }), null, 'other-income'); };
  return html`<${Screen} title=${id ? 'Edit income' : 'New income'} back="other-income" save=${{ label: 'Save income', run: save, problem: tried && problem }}>
    ${!id && html`<${Quiet}>For money that isn’t on an invoice in Harpy. Record a client’s payment on their invoice instead, so it’s only counted once.<//>`}
    <${MoneyField} label="Amount received" cents=${draft.amountCents} onChange=${amountCents => edit({ amountCents })} error=${tried && problem} />
    <${Choice} label="What it was" value=${draft.kind} choices=${OTHER_INCOME_KINDS} onChange=${kind => edit({ kind })} />
    ${draft.kind === 'OTHER' && html`<${OtherField} label="What kind of income" value=${draft.otherKind} onChange=${otherKind => edit({ otherKind })} past=${pastIncomeKinds(data)} otherwise=${OTHER_INCOME_KINDS.OTHER} example="arranging music" />`}
    <${Field} label="Who paid it" capitals="words" value=${draft.payer} onChange=${payer => edit({ payer })} help=${draft.kind === 'TIPS' && 'Or where you were playing'} />${!id && !draft.payer.trim() && html`<${Suggestions} words=${payers} onPick=${payer => edit({ payer })} />`}
    <${DateField} label="Date received" day=${draft.date} onChange=${date => edit({ date })} />${draft.date > today && html`<${Quiet}>This date hasn’t happened yet.<//>`}
    ${(data.settings.gstRegistered > 0 || stored?.gstCents > 0) && html`<${Switch} label="It includes GST" on=${withGst} onChange=${on => edit({ withGst: Boolean(on) })} help=${withGst ? `${asMoney(gstIn(draft.amountCents))} of this is GST you owe the ATO` : 'Turn on for royalties and hire charged with GST. A tip nobody had to pay usually has none.'} />`}
    <${Field} label="Notes" lines=${2} value=${draft.notes} onChange=${notes => edit({ notes })} />
    ${id && html`<${DeleteButton} label="Delete income" title="Delete this income?" onDelete=${() => remove(`${incomeName(stored)}, ${asMoney(stored.amountCents)}`, s => s.remove('other_income', id), 'other-income')}>${KEEP_RECORDS} ${DELETED_NOTE}<//>`}<//>`;
}

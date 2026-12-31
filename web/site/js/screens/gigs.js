/* Gigs the harpist puts on: the list of them, what to do for one and when, the plan for the day, and its form. */
import { Button, Chips, DateField, DeleteButton, Empty, Field, FirstFew, FormDialog, IconButton, NumberIn, OtherField, Pair, Panel, QuickActions, Quiet, Row, Rows, Screen, SectionTitle, Switch, TimeField, at, cx, html, useDraft, useFilledIn, useHarpy, useState } from '../ui.js';
import { payerOf } from '../data.js';
import { asDuration, asFullDate, asRelativeDate, asShortDate, asTime, filled, inSentence } from '../formats.js';
import { BOOKING_STATUSES, GIG_KINDS, gigKindName, ownWords, pastGigKinds } from '../words.js';
import { addGig, bookingLabel, nextPlace, reorder } from '../actions.js';
import { packingProgress } from '../sums/attention.js';
import { setListSummary } from '../sums/music.js';
import { isActive } from '../sums/planning.js';
import { DOORS_BEFORE, GIGS_TITLE, countsSummary, dayTime, demosSummary, fitted, fittingIn, gigDayPlan, gigProgress, gigToFollow, gigsAhead, gigsWithBookings, jobsOnTheDay, leadText, moved, newGig, nextTaskText, playersSummary, readyMinute, soundSummary, startingTasks, timeline, tooLate } from '../sums/gigs.js';
import { PlaceFields, SaveWhenFound, TravelNote, WAITING_LABEL, usePlaces } from './maps.js';
import { Missing } from './missing.js';
import { PlayersToBook } from './musicians.js';
import { DELETED_NOTE, bookingString } from './parts.js';

/** On Home: the gig coming up, or an invitation to plan one. */
export function GigsRow() {
  const { data, today } = useHarpy(), [next] = gigsAhead(data, today);
  return html`<${Row} title=${GIGS_TITLE} href="#/gigs" detail=${!next ? 'Plan a gig you host, such as Folk in the Yard'
    : filled([`${data.titleOf(next.booking)}, ${asShortDate(next.booking.date, today)}. ${gigProgress(data, next.gig.id).text}.`, nextTaskText(data, next.gig, next.booking, today)]).join('\n')} />`;
}
/** On a booking: the way to its plan, or to making one for an event that no client is paying for. */
export function GigPlanRow({ booking: b }) {
  const { data, today } = useHarpy(), gig = data.gigOf(b.id);
  if (gig) return html`<${Row} title="Your gig plan" detail=${gigProgress(data, gig.id).text} href=${`#/gig/${gig.id}`} />`;
  if (!isActive(b) || b.date < today || payerOf(b) !== null || !['EVENT', 'OTHER'].includes(b.type)) return null;
  return html`<${Row} title="Are you putting this on yourself?" detail=${`Plan it in ${GIGS_TITLE}, with a to-do list, musicians and tickets`} href=${`#/gig/new?booking=${b.id}`} />`;
}

/** The gigs the harpist hosts, with who plays at them and the demos they are sent. */
export function Gigs() {
  const { data, today, go } = useHarpy(), ahead = gigsAhead(data, today), coming = new Set(ahead.map(g => g.gig.id)), past = gigsWithBookings(data).filter(g => !coming.has(g.gig.id)).sort((a, b) => b.booking.date - a.booking.date);
  const row = ({ gig, booking: b }) => html`<${Row} key=${gig.id} title=${data.titleOf(b)} trailing=${asRelativeDate(b.date, today)} under=${!isActive(b) && BOOKING_STATUSES[b.status]} string=${bookingString(b)} href=${`#/gig/${gig.id}`}
    detail=${filled([b.venue, gigProgress(data, gig.id).text, coming.has(gig.id) && nextTaskText(data, gig, b, today)]).join('\n')} />`;
  return html`<${Screen} title=${GIGS_TITLE} back="home" add=${{ label: 'Plan a gig', run: () => go('gig/new') }}>
    <${QuickActions} actions=${[{ label: 'Musicians', icon: 'people', href: '#/musicians' }, { label: 'Demos', icon: 'music', href: '#/demos' }]} />
    ${ahead.length ? html`<${Rows}>${ahead.map(row)}<//>` : html`<${Empty} title="No gigs coming up">Plan one, and Harpy works out what has to be done and by when, from booking the venue to laying out the rugs.<//>`}
    ${past.length > 0 && html`<${SectionTitle}>Earlier gigs<//><${FirstFew} items=${past} more=${`Show all ${past.length}`}>${row}<//>`}<//>`;
}

const VIEWS = { todo: 'To do', day: 'On the day', details: 'Details' };
/** Where to go for the part of the gig that a task is about, and what is there. */
const PARTS = {
  BOOKING: ['the booking', g => `booking/${g.bookingId}`], MUSICIANS: ['the musicians', g => `gig/${g.id}/musicians`], SET_LIST: ['the set list', g => `set-list/${g.bookingId}`],
  DEMOS: ['the demos', g => `gig/${g.id}/demos`], SOUND: ['the sound gear', g => `gig/${g.id}/sound`], PROMOTION: ['tickets and engagement', g => `gig/${g.id}/tickets`],
};
const daysAway = days => (days < 2 ? '' : days < 21 ? `in ${days} days` : `in ${Math.floor(days / 7)} weeks`);

/** One gig: what to do and by when, the plan for the day, and everything it needs. */
export function Gig({ id, view }) {
  const { data, today, settle } = useHarpy(), gig = data.gig(id), booking = gig && data.booking(gig.bookingId), [chosen, setChosen] = useState(view), [open, setOpen] = useState(null);
  if (!booking) return html`<${Missing} />`;
  // On the day itself, the day's plan is what matters.
  const shown = VIEWS[chosen] ? chosen : booking.date === today ? 'day' : 'todo', progress = gigProgress(data, id), title = data.titleOf(booking), task = open?.id ? data.tasksFor(id).find(t => t.id === open.id) : open;
  const show = v => { setChosen(v); settle(at(`gig/${id}`, { view: v })); };
  return html`<${Screen} title="Gig" back="gigs" actions=${html`<${Button} icon="edit" href=${`#/gig/${id}/edit`}>Edit<//>`}>
    <div class="gighead"><h2>${title}</h2><p class="tempo">${filled([asRelativeDate(booking.date, today), daysAway(booking.date - today)]).join(', ')}</p>
      ${gigKindName(gig) !== title && html`<${Quiet}>${gigKindName(gig)}<//>`}${!isActive(booking) && html`<p class="error">This gig was called off.</p>`}</div>
    ${progress.total > 0 && html`<div><b class=${progress.done === progress.total && 'good'}>${progress.text}</b><progress max=${progress.total} value=${progress.done} aria-label="Done"></progress></div>`}
    <${Chips} label="What to show" value=${shown} choices=${VIEWS} onChange=${show} />
    ${shown === 'todo' ? html`<${BeforeTheDay} ...${{ gig, booking }} onOpen=${setOpen} />` : shown === 'day' ? html`<${OnTheDay} ...${{ gig, booking }} onOpen=${setOpen} />` : html`<${Details} ...${{ gig, booking }} />`}
    ${task && html`<${TaskDialog} key=${task.id} ...${{ booking, task }} onClose=${() => setOpen(null)} />`}<//>`;
}
const blankTask = (gig, daysBefore) => ({ gigId: gig.id, title: '', daysBefore, state: 'TO_DO', who: '', notes: '', minutes: 0, atMinute: null, alongside: 0, part: 'NONE' });
/** The to-do list as a timeline: everything due by the same day is together, under how long before the gig that is. */
function BeforeTheDay({ gig, booking, onOpen }) {
  const { data, today, act } = useHarpy(), dues = timeline(data, gig), fitting = isActive(booking) ? fittingIn(data, gig, today) : [];
  return html`${fitting.length > 0 && html`<${Panel}><b>Some of this should have been done by now.</b><${Quiet}>Harpy can spread what is left over the time before the gig.<//>
      <div class="buttons-row end"><${Button} kind="plain" onClick=${() => act(s => fitting.forEach(t => s.put('gig_tasks', t)))}>Fit it into the time left<//></div><//>`}
    ${!dues.length && html`<${Quiet}>Nothing to do before the day yet.<//>`}
    ${dues.map(due => {
      const left = due.tasks.some(t => t.state === 'TO_DO'), late = left && isActive(booking) && due.day < today;
      return html`<${SectionTitle} key=${`due${due.daysBefore}`} action=${html`<span class=${!left ? 'good' : late ? 'error' : 'quiet'}>${!left ? 'Done' : late ? `Was due ${asShortDate(due.day, today)}` : `By ${inSentence(due.day, today)}`}</span>`}>${leadText(due.daysBefore)}<//>
        <${Rows}>${due.tasks.map(t => html`<${TaskRow} key=${t.id} ...${{ gig, task: t, onOpen }} />`)}<//>`;
    })}
    <${Button} kind="plain" icon="add" onClick=${() => onOpen(blankTask(gig, Math.min(7, Math.max(1, booking.date - today - 7))))}>Add something to do<//>`;
}
function TaskRow({ gig, task: t, time, length, children, onOpen }) {
  const { act } = useHarpy(), [words, route] = PARTS[t.part] ?? [], facts = filled([t.state === 'NOT_NEEDED' && 'Not needed', length, t.who, t.notes]);
  return html`<div class=${cx('row', t.state !== 'TO_DO' && 'packed')}>
    <input class="tick" type="checkbox" aria-label=${`Done: ${t.title}`} checked=${t.state === 'DONE'} disabled=${t.state === 'NOT_NEEDED'} onChange=${e => act(s => s.put('gig_tasks', { id: t.id, state: e.target.checked ? 'DONE' : 'TO_DO' }))} />
    <button type="button" class="words" onClick=${() => onOpen(t)}>${time && html`<small class="when">${time}</small>`}<b>${t.title}</b>${facts.length > 0 && html`<span>${facts.join('\n')}</span>`}</button>
    ${children}${route && html`<${IconButton} icon="right" label=${`Open ${words}`} href=${`#/${route(gig)}`} />`}
    ${t.part === 'MUSICIANS' && t.state !== 'NOT_NEEDED' && html`<${PlayersToBook} gigId=${gig.id} />`}</div>`;
}
/** When to start each job so that everything is ready as the doors open. */
function OnTheDay({ gig, booking, onOpen }) {
  const { data, act } = useHarpy(), ready = readyMinute(data, gig), plan = gigDayPlan(data, gig), jobs = jobsOnTheDay(data, gig);
  const move = (t, step, icon, words) => { const order = moved(jobs, t, step); return order && html`<${IconButton} icon=${icon} label=${`Do ${t.title} ${words}`} onClick=${() => act(s => reorder(s, 'gig_tasks', order))} />`; };
  return html`<p class="quiet">${plan.length ? `Start at ${dayTime(plan[0].start)} to have everything ready by ${asTime(ready)}. Choose a job to change how long it takes.` : 'Nothing planned for the day yet.'}</p>
    ${tooLate(plan, ready).map(j => html`<p class="warning">“${j.task.title}” finishes at ${asTime(j.end)}, after ${gig.doorsMinute !== null ? 'the doors open' : 'the music starts'}.</p>`)}
    <${Rows}>${plan.map(({ task: t, start }) => html`<${TaskRow} key=${t.id} ...${{ gig, task: t, onOpen }} time=${dayTime(start)}
        length=${t.minutes === 0 ? 'How long does it take?' : `${asDuration(t.minutes)}${t.atMinute !== null ? ', at a set time' : ''}${t.alongside ? ', while you get on with the rest' : ''}`}><span class="moves">${move(t, -1, 'up', 'earlier')}${move(t, 1, 'down', 'later')}</span><//>`)}
      ${jobs.filter(t => t.state === 'NOT_NEEDED').map(t => html`<${TaskRow} key=${t.id} ...${{ gig, task: t, onOpen }} />`)}
      ${plan.length > 0 && html`${gig.doorsMinute !== null && html`<div class="row moment"><b>${asTime(gig.doorsMinute)}</b>Doors open</div>`}<div class="row moment"><b>${asTime(booking.startMinute)}</b>Music starts</div>`}<//>
    <${Button} kind="plain" icon="add" onClick=${() => onOpen(blankTask(gig, 0))}>Add a job for the day<//>`;
}
/** Each part of the gig, with how it is going. */
function Details({ gig, booking: b }) {
  const { data, today } = useHarpy();
  return html`<${Rows}>
    <${Row} title="Date, time and venue" href=${`#/booking/${b.id}`} detail=${filled([`${asRelativeDate(b.date, today)}, ${asTime(b.startMinute)} to ${asTime(b.endMinute)}`, gig.doorsMinute !== null && `Doors open at ${asTime(gig.doorsMinute)}`, b.venue.trim() || 'No venue yet']).join('\n')} />
    <${Row} title="Musicians" detail=${playersSummary(data, gig.id)} href=${`#/gig/${gig.id}/musicians`} />
    <${Row} title="Set list" detail=${setListSummary(data, b.id)} href=${`#/set-list/${b.id}`} />
    <${Row} title="Demos" detail=${demosSummary(data, gig)} href=${`#/gig/${gig.id}/demos`} />
    <${Row} title="Sound gear" detail=${soundSummary(data, gig.id)} href=${`#/gig/${gig.id}/sound`} />
    <${Row} title="Tickets and engagement" detail=${countsSummary(data, gig)} href=${`#/gig/${gig.id}/tickets`} />
    <${Row} title="Packing list" detail=${packingProgress(data, b.id).text} href=${`#/packing/${b.id}`} /><//>`;
}
/** Adds something to do, or changes it. */
function TaskDialog({ booking, task, onClose }) {
  const { data, act, remove } = useHarpy(), stored = task.id && task, [draft, set] = useFilledIn(() => (task.id ? data.tasksFor(task.gigId).find(t => t.id === task.id) ?? task : task), stored), day = draft.daysBefore === 0;
  const save = () => {
    const whole = { ...draft, title: draft.title.trim(), who: draft.who.trim(), notes: draft.notes.trim(), atMinute: day ? draft.atMinute : null };
    onClose();
    act(s => s.put('gig_tasks', stored ? whole : { ...whole, position: nextPlace(data.tasksFor(task.gigId)) }));
  };
  return html`<${FormDialog} title=${stored ? 'Change this' : 'Something to do'} canSave=${draft.title.trim()} onSave=${save} onClose=${onClose} onDelete=${stored && (() => { onClose(); remove(`To do, ${stored.title}`, s => s.remove('gig_tasks', stored.id)); })}>
    <${Field} label="What to do" value=${draft.title} onChange=${title => set({ title })} autofocus=${!stored} />
    <${Switch} label="It’s a job for the day" on=${day} onChange=${on => set({ daysBefore: on ? 0 : Math.max(1, task.daysBefore) })} />
    ${day ? html`<${NumberIn} label="How long it takes" suffix="min" most=${1440} value=${draft.minutes} onChange=${minutes => set({ minutes })} help=${draft.minutes >= 60 && asDuration(draft.minutes)} />
      <${Switch} label="It happens at a set time" help="Such as a time of prayer. Harpy plans the other jobs around it." on=${draft.atMinute !== null} onChange=${on => set({ atMinute: on ? Math.max(0, booking.startMinute - 60) : null, alongside: 0 })} />
      ${draft.atMinute !== null ? html`<${TimeField} label="Starts at" minute=${draft.atMinute} onChange=${atMinute => set({ atMinute })} />`
        : html`<${Switch} label="Someone else does it" help="It can go on while you do the next job." on=${draft.alongside} onChange=${alongside => set({ alongside })} />`}`
      : html`<${DateField} label="Do it by" day=${booking.date - draft.daysBefore} onChange=${by => set({ daysBefore: Math.min(730, Math.max(1, booking.date - by)) })} /><${Quiet}>${leadText(draft.daysBefore)}. It moves if the gig does.<//>`}
    <${Field} label="Who" help="Who is doing it, or who you booked" value=${draft.who} onChange=${who => set({ who })} />
    <${Field} label="Notes" lines=${2} value=${draft.notes} onChange=${notes => set({ notes })} />
    <${Switch} label="Not needed for this gig" on=${draft.state === 'NOT_NEEDED'} onChange=${on => set({ state: on ? 'NOT_NEEDED' : 'TO_DO' })} /><//>`;
}

// The form

const KindFields = ({ gig, onChange }) => {
  const { data } = useHarpy();
  return html`<${Chips} label="What kind of gig" value=${gig.kind} choices=${GIG_KINDS} onChange=${kind => onChange({ kind })} />
    ${gig.kind === 'OTHER' && html`<${OtherField} label="What kind of gig" value=${gig.otherKind} onChange=${otherKind => onChange({ otherKind })} past=${pastGigKinds(data)} example="an album launch" />`}`;
};
const DoorsFields = ({ gig, start, onChange }) => html`<${Switch} label="Doors open before the music" help="Jobs on the day are timed to be finished by then" on=${gig.doorsMinute !== null} onChange=${on => onChange({ doorsMinute: on ? Math.max(0, start - DOORS_BEFORE) : null })} />
  ${gig.doorsMinute !== null && html`<${TimeField} label="Doors open" minute=${gig.doorsMinute} onChange=${doorsMinute => onChange({ doorsMinute })} />`}`;

/** Without an [id] it plans a new gig, for [booking] if that is in the calendar already. */
export function EditGig({ id, booking }) { return id ? html`<${ChangeGig} id=${id} />` : html`<${PlanGig} given=${booking} />`; }
function ChangeGig({ id }) {
  const { data, today, finish, remove } = useHarpy(), stored = data.gig(id), booking = stored && data.booking(stored.bookingId), [draft, edit] = useDraft(() => stored, stored);
  if (!booking) return html`<${Missing} />`;
  const save = () => finish(s => s.put('gigs', { ...draft, otherKind: ownWords(draft.kind === 'OTHER', draft.otherKind) }), null, `gig/${id}`);
  return html`<${Screen} title="Edit gig" back=${`gig/${id}`} save=${{ run: save }}>
    <${KindFields} gig=${draft} onChange=${edit} />
    <${Rows}><${Row} title="Name, date, times and venue" detail=${`${data.titleOf(booking)}, ${asRelativeDate(booking.date, today)}. The to-do list moves with the date.`} href=${`#/booking/${booking.id}/edit`} /><//>
    <${DoorsFields} gig=${draft} start=${booking.startMinute} onChange=${edit} />
    <${NumberIn} label="How many tickets there are" help="Leave it at 0 if there is no limit" most=${99_999} value=${draft.tickets} onChange=${tickets => edit({ tickets })} />
    <${DeleteButton} label="Delete gig" title="Delete this gig?" onDelete=${() => remove(`Gig, ${bookingLabel(data, booking, today)}`, s => s.remove('bookings', booking.id), 'gigs')}>
      ${`Its to-do list, sound gear and ticket numbers go, and so does its booking, with the set list and packing list. Musicians and demos stay. ${DELETED_NOTE}`}<//><//>`;
}
function PlanGig({ given }) {
  const { data, today, finish } = useHarpy(), known = data.booking(given), [tried, setTried] = useState(false);
  const [form, edit] = useDraft(() => { const fresh = newGig(data, 'FOLK_IN_THE_YARD', '', today); return { ...(known ? { gig: { ...fresh.gig, doorsMinute: null }, booking: known, needsDate: false } : fresh), touched: false }; });
  const { gig, booking } = form, set = change => edit({ booking: { ...booking, ...change }, touched: true }), left = booking.date - today;
  const places = usePlaces(booking, form.needsDate, change => edit(latest => ({ booking: change(latest.booking), touched: true })));
  const tasks = startingTasks(data, gig.kind, gig.otherKind), before = data.booking(gigToFollow(data, gig.kind, gig.otherKind)?.bookingId), problem = form.needsDate && 'Choose a date. You can change it later, and the to-do list moves with it.';
  // Nothing typed about the gig is lost by changing what kind it is.
  const change = more => edit(more.kind && more.kind !== gig.kind && !known && !form.touched ? newGig(data, more.kind, gig.otherKind, today) : { gig: { ...gig, ...more } });
  const save = () => { setTried(true); if (!problem && places.readyToSave()) finish(s => addGig(s, { gig, booking }, fitted(tasks, left)), made => `gig/${made}`); };
  return html`<${Screen} title="Plan a gig" back="gigs" save=${{ label: places.waiting ? WAITING_LABEL : 'Make the plan', run: save, problem: tried && (problem || places.saveProblem) }}>
    <${SaveWhenFound} places=${places} save=${save} />
    <${KindFields} gig=${gig} onChange=${change} />
    ${known ? html`<${Panel}><b>${data.titleOf(booking)}</b><${Quiet}>${asFullDate(booking.date, today)}. Already in your calendar.<//><//>`
      : html`<${Field} label="Name (optional)" capitals="words" value=${booking.title} onChange=${title => set({ title })} help=${!booking.title.trim() && `Leave empty to call it “${gigKindName(gig)}”`} />
        <${SectionTitle}>When<//>
        <${DateField} label="Date" day=${form.needsDate ? null : booking.date} help=${form.needsDate ? 'Not chosen yet' : undefined} onChange=${date => edit({ booking: { ...booking, date }, needsDate: false, touched: true })} />
        <${Pair}><${TimeField} label="Music starts" minute=${booking.startMinute} onChange=${m => edit({ booking: { ...booking, startMinute: m }, gig: { ...gig, doorsMinute: gig.doorsMinute === null ? null : Math.max(0, gig.doorsMinute + m - booking.startMinute) }, touched: true })} />
          <${TimeField} label="Finishes" minute=${booking.endMinute} onChange=${endMinute => set({ endMinute })} /><//>`}
    <${DoorsFields} gig=${gig} start=${booking.startMinute} onChange=${more => edit({ gig: { ...gig, ...more } })} />
    ${!known && html`<${SectionTitle}>Where<//>
      <${PlaceFields} places=${places} venueHelp="Leave it empty if you haven’t chosen one yet" /><${TravelNote} places=${places} offers=${false} />`}
    <${SectionTitle}>To-do list<//>
    <p class="quiet">Starts with ${tasks.length} things to do, each with a date to do it by. ${before && `They come from ${data.titleOf(before)} on ${asShortDate(before.date, today)}, with the times you set for it. `}You can change, add and remove them afterwards.${
      !form.needsDate && left > 0 && Math.max(...tasks.map(t => t.daysBefore)) > left && ' There is less time than usual, so Harpy brings the dates closer together to fit.'}</p><//>`;
}

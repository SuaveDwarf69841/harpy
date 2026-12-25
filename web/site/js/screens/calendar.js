/* One week drawn hour by hour with everything in it listed below, or every booking as a list. */
import { Button, Chips, Confirm, DateField, Empty, Field, FirstFew, FormDialog, IconButton, Panel, Row, Rows, Screen, SectionTitle, asHour, cx, html, useFilledIn, useHarpy, useState } from '../ui.js';
import { asFullDate, asSentence, asShortDate, asTime, count, dateOf, groupBy, monday, monthLabel, shortWeekday, sorted } from '../formats.js';
import { BOOKING_STATUSES, typeName } from '../words.js';
import { stillInvoiced } from '../sums/settling.js';
import { aheadOff, bookingCount, bookingsIn, canPutBack, clashesWith, clock, daysOf, hoursShown, isActive, lessonCount, offOn, onDay, playingTimes, startOf, stripsOn, timeBlock, timeOffName, upcoming, weekName } from '../sums/planning.js';
import { cancelBookings } from '../actions.js';
import { BookingRow, bookingString } from './parts.js';

const VIEWS = { WEEK: 'Week', AHEAD: 'Coming up', PAST: 'Past' };
/** What was open, for coming back to. */
let kept = { view: 'WEEK', day: null };

export function Calendar({ day }) {
  const { today } = useHarpy(), [state, setState] = useState(() => ({ ...kept, ...(day ? { view: 'WEEK', day: Number(day) } : {}) })), selected = state.day ?? today;
  const change = more => setState(old => (kept = { ...old, ...more }));
  return html`<${Screen} title="Calendar" wide add=${{ label: 'Add booking', run: () => { location.hash = `#/booking/new${state.view === 'WEEK' ? `?date=${selected}` : ''}`; } }}
    actions=${html`${state.view === 'WEEK' && monday(selected) !== monday(today) && html`<${Button} kind="plain" onClick=${() => change({ day: today })}>Today<//>`}<${Button} kind="plain" icon="off" href="#/time-off">Time off<//>`}>
    <${Chips} label="View" value=${state.view} choices=${VIEWS} onChange=${view => change({ view })} />
    ${state.view === 'WEEK' ? html`<${Week} selected=${selected} onPick=${d => change({ day: d })} />` : html`<${BookingList} past=${state.view === 'PAST'} />`}<//>`;
}

function Week({ selected, onPick }) {
  const { data, today } = useHarpy(), [all, setAll] = useState(null), [picking, setPicking] = useState(false), from = monday(selected), week = [...Array(7).keys()].map(i => from + i);
  // This week starts from today, unless an earlier day is asked for.
  const first = monday(today) === from && selected >= today && all !== from ? today : from, listed = d => onDay(data.bookings, d).filter(b => b.date === d || d === first), earlier = week.some(d => d < first && listed(d).length);
  const turn = weeks => onPick(monday(today) === from + 7 * weeks ? today : from + 7 * weeks), rest = week.filter(d => d >= first), off = rest.map(d => offOn(data.timeOff, d));
  const pick = d => { onPick(d); setTimeout(() => document.getElementById(`day${d}`)?.scrollIntoView({ behavior: 'smooth', block: 'nearest' }), 30); };
  return html`<div>
      <div class="weekbar"><h2>${weekName(from, today)}</h2>
        <${Button} kind="plain" icon="calendar" onClick=${() => setPicking(true)}>Go to a date<//><${IconButton} icon="left" label="Previous week" onClick=${() => turn(-1)} /><${IconButton} icon="right" label="Next week" onClick=${() => turn(1)} /></div>
      <${WeekGrid} week=${week} selected=${selected} onPick=${pick} />
    </div>
    ${earlier && html`<${Button} kind="plain" onClick=${() => setAll(from)}>Show earlier this week<//>`}
    ${rest.every(d => !listed(d).length) ? (off.every(Boolean)
      ? html`<${Empty} title=${earlier ? 'Off for the rest of the week' : 'You’re off this week'}>${timeOffName(off[0])}, ${daysOf(off[0])}.<//>`
      : html`<${Empty} title=${earlier ? 'Nothing more this week' : 'Nothing on this week'}>Choose a day above, then add a booking.<//>`)
      : rest.map(d => (listed(d).length ? html`<${Day} key=${d} day=${d} bookings=${listed(d)} />` : html`<${FreeDay} key=${d} day=${d} />`))}
    ${picking && html`<${GoTo} day=${selected} onClose=${() => setPicking(false)} onPick=${d => { setPicking(false); onPick(d); }} />`}`;
}
function GoTo({ day, onPick, onClose }) {
  const [draft, setDraft] = useState(day);
  return html`<${FormDialog} title="Go to a date" save="Go" onClose=${onClose} onSave=${() => onPick(draft)}><${DateField} label="Date" day=${draft} onChange=${setDraft} /><//>`;
}
function FreeDay({ day }) {
  const { data, today } = useHarpy(), off = offOn(data.timeOff, day);
  return html`<a class="freeday" id=${`day${day}`} href=${`#/booking/new?date=${day}`} title="Add a booking"><span>${asFullDate(day, today)}</span><small>${off ? timeOffName(off) : 'Nothing on'}</small></a>`;
}
function Day({ day, bookings }) {
  const { data, today } = useHarpy(), off = offOn(data.timeOff, day), blocks = bookings.filter(isActive).map(timeBlock), span = [Math.min(...blocks.map(b => b.leave)), Math.max(...blocks.map(b => b.home))];
  return html`<div id=${`day${day}`} style="scroll-margin: 80px"><${SectionTitle}>${asFullDate(day, today)}<//>${off && html`<p class="quiet">${timeOffName(off)}</p>`}</div>
    ${bookings.map(b => html`<${BookingCard} key=${b.id} booking=${b} day=${day} span=${span} />`)}`;
}

/** Names what a booking runs into once travel and setup are counted. */
export function ClashText({ clashes }) {
  const { data } = useHarpy();
  return clashes.length > 0 && html`<p class="error">Overlaps with ${data.titleOf(clashes[0])}${clashes.length === 1 ? '' : clashes.length === 2 ? ' and 1 other' : ` and ${clashes.length - 1} others`}</p>`;
}
export const Status = ({ status }) => html`<span class=${cx('status', status === 'ENQUIRY' ? 'warning' : status !== 'CANCELLED' && 'good')}>${BOOKING_STATUSES[status]}</span>`;
/** A booking in the day list, with its whole block drawn against the hours the day covers. */
function BookingCard({ booking: b, day, span: [from, to] }) {
  const { data } = useHarpy(), block = timeBlock(b), at = m => `${((m - from) / Math.max(1, to - from)) * 100}%`, part = (kind, a, z) => z > a && html`<i class=${kind} style=${{ left: at(a), width: `${((z - a) / Math.max(1, to - from)) * 100}%` }}></i>`;
  return html`<a class="booking" href=${`#/booking/${b.id}`} style=${{ '--string': `var(--${bookingString(b)})` }}><i class=${cx('string', b.status === 'ENQUIRY' && 'open')}></i><div>
    <span class="top"><b>${data.titleOf(b)}</b>${b.status !== 'CONFIRMED' && html`<${Status} status=${b.status} />`}</span>
    <span>${playingTimes(b)}${b.date < day && ', from the day before'}</span>${b.venue.trim() && html`<span class="quiet">${b.venue}</span>`}
    ${isActive(b) && html`${b.travelMinutes + b.setupMinutes > 0 && html`<span class="plucked">${part('thin', block.leave, block.home)}${part('mid', block.arrive, block.start)}${part('full', block.start, block.end)}</span>
      <small class="quiet">${b.travelMinutes > 0 ? 'Leave' : 'Set up from'} ${clock(b, block.leave)}${b.travelMinutes > 0 && `, home ${clock(b, block.home)}`}</small>`}<${ClashText} clashes=${clashesWith(data.bookings, b)} />`}
  </div></a>`;
}

/**
 * A harp string for each day, with its bookings on it as on a booking's own plan: thin while travelling,
 * thicker for setup, full while playing. A red edge marks an overlap, and slanted lines are time off.
 */
function WeekGrid({ week, selected, onPick }) {
  const { data, today, minute } = useHarpy(), days = week.map(d => stripsOn(data.bookings, d)), [first, last] = hoursShown(days.flat()), step = 40, tall = (last - first) * step + 12;
  const y = m => (m / 60 - first) * step + 6, hours = [...Array(last - first + 1).keys()].map(i => first + i).filter(h => h % 2 === 0);
  return html`<div class="weekgrid" style=${{ '--tall': `${tall}px` }}>
    <span></span>${week.map((d, i) => html`<button type="button" class=${cx('dayhead', d === today && 'today')} aria-pressed=${d === selected} onClick=${() => onPick(d)}
      aria-label=${`${asFullDate(d, today)}${days[i].length ? `, ${count(days[i].length, 'booking', 'bookings')}` : ''}`}><small>${shortWeekday(d)}</small><b>${dateOf(d).day}</b></button>`)}
    <div class="hours" aria-hidden="true">${hours.map(h => html`<span style=${{ top: `${y(h * 60)}px` }}>${asHour(h)}</span>`)}</div>
    ${week.map((d, i) => html`<div class=${cx('day', d === today && 'today', offOn(data.timeOff, d) && 'off')} onClick=${e => { if (!e.target.closest('a')) onPick(d); }}>
      ${hours.map(h => html`<i class="line" style=${{ top: `${y(h * 60)}px` }}></i>`)}
      ${d === today && minute >= first * 60 && minute <= last * 60 && html`<i class="now" style=${{ top: `${y(minute)}px` }}></i>`}
      ${days[i].map(s => html`<${Block} key=${s.booking.id} strip=${s} y=${y} />`)}</div>`)}
  </div>`;
}
function Block({ strip: { booking: b, from, to, start, end, lane, lanes }, y }) {
  const { data } = useHarpy(), top = y(from), wide = 84 / lanes, setup = start - b.setupMinutes, label = `${data.titleOf(b)}, ${playingTimes(b)}`, height = y(end) - y(start) - 1.5, tall = height >= 34;
  return html`<a class=${cx('block', b.status === 'ENQUIRY' && 'open', clashesWith(data.bookings, b).length > 0 && 'clash')} href=${`#/booking/${b.id}`} title=${label} aria-label=${label}
    style=${{ '--string': `var(--${bookingString(b)})`, top: `${top}px`, height: `${Math.max(5, y(to) - top)}px`, left: `${8 + lane * wide}%`, width: `${wide - (lane < lanes - 1 ? 4 : 0)}%` }}>
    ${b.travelMinutes > 0 && html`<i class="travel"></i>`}${b.setupMinutes > 0 && html`<i class="setup" style=${{ top: `${y(setup) - top}px`, height: `${y(start) - y(setup)}px` }}></i>`}
    <span class=${cx('play', !tall && 'low')} style=${{ top: `${y(start) - top}px`, height: `${Math.max(5, height)}px` }}>${height >= 16 && html`<b>${asTime(b.startMinute).split(' ')[0]}</b>`}${height >= 16 && html`<span>${tall ? data.titleOf(b) : ` ${b.title.trim() || data.whoFor(b) || typeName(b)}`}</span>`}</span></a>`;
}

function BookingList({ past }) {
  const { data, today } = useHarpy(), ahead = upcoming(data.bookings, today), gone = new Set(ahead), shown = past ? sorted(data.bookings.filter(b => !gone.has(b)), b => -startOf(b)) : ahead;
  if (!shown.length) {
    return past ? html`<${Empty} title="No past bookings">Bookings move here once their day has gone, or when you cancel them.<//>`
      : html`<${Empty} title="No bookings coming up" action=${{ label: 'Add booking', href: '#/booking/new' }}>Weddings, events and lessons you add will be listed here.<//>`;
  }
  return [...groupBy(shown, b => monthLabel(b.date))].map(([month, bookings]) => html`<${SectionTitle}>${month}<//><${Rows}>${bookings.map(b => html`<${BookingRow} key=${b.id} booking=${b} />`)}<//>`);
}

// Time off

export function TimeOff() {
  const { data, today } = useHarpy(), [editing, setEditing] = useState(null), [earlier, setEarlier] = useState(false), ahead = aheadOff(data.timeOff, today), gone = sorted(data.timeOff.filter(o => o.lastDay < today), o => -o.firstDay);
  return html`<${Screen} title="Time off" back="calendar" add=${{ label: 'Add time off', run: () => setEditing({}) }}>
    ${!ahead.length && html`<${Empty} title="No time off coming up">Add school holidays and other days you aren’t working. Weekly lessons can then skip them, and a booking on one of those days will say so.<//>`}
    ${ahead.map(o => html`<${Off} key=${o.id} off=${o} onEdit=${() => setEditing(o)} />`)}
    ${gone.length > 0 && !earlier && html`<${Button} kind="plain" onClick=${() => setEarlier(true)}>Show earlier time off<//>`}
    ${earlier && html`<${Rows}>${gone.map(o => html`<${Row} key=${o.id} title=${timeOffName(o)} detail=${daysOf(o)} string="outline" onClick=${() => setEditing(o)} />`)}<//>`}
    ${editing && html`<${TimeOffDialog} stored=${editing.id ? editing : null} onClose=${() => setEditing(null)} />`}<//>`;
}
function Off({ off, onEdit }) {
  const { data, today, minute, act } = useHarpy(), [cancelling, setCancelling] = useState(false), booked = bookingsIn(data, off, today, minute), lessons = booked.filter(b => b.type === 'LESSON'), cancelled = canPutBack(data, off, today, minute), invoiced = stillInvoiced(data, off, today), one = lessons.length === 1;
  return html`<${Panel}>
      <div class="section" style="margin: 0"><h2>${timeOffName(off)}</h2><${IconButton} icon="edit" label="Edit time off" onClick=${onEdit} /></div><p>${daysOf(off)}</p>
      ${booked.length > 0 && html`<p class="warning">${bookingCount(booked)} still in your calendar</p>`}
      ${lessons.length > 0 && html`<div class="buttons-row end"><${Button} kind="plain" onClick=${() => setCancelling(true)}>Cancel ${one ? 'the lesson' : `the ${lessons.length} lessons`}<//></div>`}
      ${cancelled.length > 0 && html`<p class="quiet">${count(cancelled.length, 'cancelled lesson', 'cancelled lessons')} that nobody has been told about</p>
        <div class="buttons-row end"><${Button} kind="plain" onClick=${() => act(s => cancelled.forEach(b => s.put('bookings', { ...b, status: 'CONFIRMED' })))}>Put ${cancelled.length === 1 ? 'it' : 'them'} back<//></div>`}<//>
    ${booked.length > 0 && html`<${FirstFew} items=${booked} more=${`Show all ${booked.length}`}>${b => html`<${Row} key=${b.id} title=${data.titleOf(b)} detail=${playingTimes(b)} trailing=${asShortDate(b.date, today)} string=${bookingString(b)} href=${`#/booking/${b.id}`} />`}<//>`}
    ${invoiced.length > 0 && html`<${SectionTitle}>Cancelled, but still on an invoice<//><${FirstFew} items=${invoiced} more=${`Show all ${invoiced.length}`}>${({ booking: b, invoices }) => html`<${Row} key=${b.id} title=${data.titleOf(b)}
      detail=${`On ${asSentence(invoices.map(i => i.number))}. Open it to settle that.`} trailing=${asShortDate(b.date, today)} string="outline" href=${`#/booking/${b.id}`} />`}<//>`}
    ${cancelling && html`<${Confirm} title=${`Cancel ${lessonCount(lessons.length)}?`} yes=${`Cancel ${one ? 'it' : 'them'}`} no=${`Keep ${one ? 'it' : 'them'}`} onClose=${() => setCancelling(false)} onYes=${() => { setCancelling(false); act(s => cancelBookings(s, lessons, today)); }}>
      They stay in your calendar, marked as cancelled. Harpy then writes a message for each client, for you to check and send. Any that are already on an invoice are then listed here, so that you can settle them.<//>`}`;
}
/** Time off, stored or new. [start] is the day a new one begins with. */
export function TimeOffDialog({ stored, start, onClose }) {
  const { data, today, act, remove } = useHarpy(), now = data.timeOff.find(o => o.id === stored?.id), [draft, edit] = useFilledIn(() => now ?? { title: '', firstDay: start ?? today, lastDay: start ?? today }, now);
  return html`<${FormDialog} title=${stored ? 'Edit time off' : 'Add time off'} onClose=${onClose} onDelete=${stored && (() => { remove('Time off', s => s.remove('time_off', stored.id)); onClose(); })}
    onSave=${async () => { if ((await act(s => s.put('time_off', { ...draft, title: draft.title.trim(), lastDay: Math.max(draft.firstDay, draft.lastDay) }))).done) onClose(); }}>
    <${Field} label="Name (optional)" value=${draft.title} onChange=${title => edit({ title })} help="Such as summer holidays" />
    <${DateField} label="First day" day=${draft.firstDay} onChange=${d => edit({ firstDay: d, lastDay: Math.max(d, draft.lastDay) })} />
    <${DateField} label="Last day" day=${draft.lastDay} onChange=${d => edit({ lastDay: d, firstDay: Math.min(d, draft.firstDay) })} /><//>`;
}

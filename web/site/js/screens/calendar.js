/* The calendar, laid out like Google Calendar: a day, three days, a week or a month of coloured blocks, or everything one after another. And time off. */
import { Button, Confirm, DateField, Dialog, Empty, Field, FirstFew, FormDialog, Icon, IconButton, Panel, Row, Rows, Screen, SectionTitle, asHour, cx, html, useFilledIn, useHarpy, useLayoutEffect, useMemo, useRef, useState } from '../ui.js';
import { DAY, asFullDate, asLongDate, asSentence, asShortDate, asTime, count, dateOf, groupBy, monday, monthLabel, shortWeekday, sorted } from '../formats.js';
import { BOOKING_STATUSES } from '../words.js';
import { stillInvoiced } from '../sums/settling.js';
import { barsIn, briefTime, briefTimes, briefTitle, clashTimes, clashingPairs, firstHour, monthDay, monthEnd, monthStart, scheduleOf, spanName, stripsOn } from '../sums/calendar.js';
import { aheadOff, bookingCount, bookingsIn, canPutBack, clashesWith, clock, daysOf, isActive, lessonCount, offOn, playingTimes, timeBlock, timeOffName } from '../sums/planning.js';
import { cancelBookings } from '../actions.js';
import { bookingString } from './parts.js';
import { EventFacts, EventHead, paintOf } from './event.js';

const VIEWS = { SCHEDULE: 'Schedule', DAY: 'Day', THREE_DAYS: '3 days', WEEK: 'Week', MONTH: 'Month' }, DAYS = { DAY: 1, THREE_DAYS: 3, WEEK: 7 };
/** What was open, for coming back to. */
let kept = { view: 'WEEK', day: null };
/** The tabs are along the bottom, and there is no room for a card over the calendar. */
const isPhone = () => matchMedia('(max-width: 820px)').matches;

/** [day] is one to open on. */
export function Calendar({ day }) {
  const { data, today } = useHarpy(), [{ view, day: chosen, slot }, setState] = useState(() => ({ ...kept, ...(day ? { view: 'DAY', day: Number(day) } : {}) })), [picking, setPicking] = useState(false), [open, setOpen] = useState(null);
  const at = chosen ?? today, change = more => setState(old => { const next = { ...old, slot: null, ...more }; kept = { view: next.view, day: next.day }; return next; });
  const days = DAYS[view], from = view === 'WEEK' ? monday(at) : view === 'MONTH' ? monthStart(at) : at, to = days ? from + days - 1 : view === 'MONTH' ? monthEnd(at) : at;
  // Turning back to the page with today on it chooses today again.
  const turn = by => {
    const first = days ? from + by * days : by < 0 && at > monthStart(at) && view === 'SCHEDULE' ? monthStart(at) : monthStart(at, by), last = days ? first + days - 1 : monthEnd(first);
    change({ day: today >= first && today <= last && (today - at) * by > 0 ? today : first });
  };
  const show = d => change({ view: 'DAY', day: d }), what = days === 1 ? 'day' : view === 'THREE_DAYS' ? '3 days' : view === 'WEEK' ? 'week' : 'month', name = spanName(from, to, today);
  const look = (e, booking) => { if (isPhone() || e.ctrlKey || e.metaKey || e.shiftKey) return; e.preventDefault(); setOpen(booking.id); };
  const about = slot ? `?date=${slot.day}&start=${slot.minute}` : view === 'DAY' ? `?date=${at}` : '';
  return html`<${Screen} title="Calendar" class=${cx('calendar', view !== 'SCHEDULE' && 'paged')} add=${{ label: 'Add booking', run: () => { location.hash = `#/booking/new${about}`; } }}
    tools=${html`<${Button} kind="outlined" onClick=${() => change({ day: today })}>Today<//>
      <${IconButton} icon="left" label=${`Previous ${what}`} onClick=${() => turn(-1)} /><${IconButton} icon="right" label=${`Next ${what}`} onClick=${() => turn(1)} />
      <button type="button" class="span" onClick=${() => setPicking(true)} title="Go to a date" aria-label=${`${name}, go to a date`}><span>${name}</span><${Icon} name="down" /></button>`}
    actions=${html`<span class="views"><select aria-label="View" value=${view} onChange=${e => change({ view: e.target.value })}>${Object.entries(VIEWS).map(([key, label]) => html`<option value=${key} selected=${key === view}>${label}</option>`)}</select><${Icon} name="down" /></span>
      <a class="btn plain timeoff" href="#/time-off"><${Icon} name="off" /><span>Time off</span></a>`}>
    ${days ? html`<${Hours} key=${view} first=${from} count=${days} slot=${slot} onSlot=${s => change({ slot: s, day: chosen })} onDay=${show} onOpen=${look} />`
      : view === 'MONTH' ? html`<${Month} first=${from} onDay=${show} onOpen=${look} />`
        : html`<${Schedule} from=${at} onEarlier=${d => change({ day: d })} onOpen=${look} />`}
    ${picking && html`<${GoTo} day=${at} onClose=${() => setPicking(false)} onPick=${d => { setPicking(false); change({ day: d }); }} />`}
    ${open && data.booking(open) && html`<${EventCard} booking=${data.booking(open)} onClose=${() => setOpen(null)} />`}<//>`;
}
function GoTo({ day, onPick, onClose }) {
  const [draft, setDraft] = useState(day);
  return html`<${FormDialog} title="Go to a date" save="Go" onClose=${onClose} onSave=${() => onPick(draft)}><${DateField} label="Date" day=${draft} onChange=${setDraft} /><//>`;
}
/** Everything about a booking without leaving the calendar. */
function EventCard({ booking, onClose }) {
  const { data } = useHarpy(), clashes = isActive(booking) ? clashesWith(data.bookings, booking) : [];
  return html`<${Dialog} title=${data.titleOf(booking)} heading=${html`<${EventHead} booking=${booking} status />`} onClose=${onClose} buttons=${html`<${Button} kind="plain" onClick=${onClose}>Close<//><${Button} icon="edit" href=${`#/booking/${booking.id}/edit`}>Edit<//><${Button} kind="main" href=${`#/booking/${booking.id}`}>Open booking<//>`}>
    ${clashes.length > 0 && html`<p class="overlap">Overlaps with ${asSentence(clashes.map(b => data.titleOf(b)))}</p>`}
    <${EventFacts} booking=${booking} /><//>`;
}

/** What a day says to a screen reader: "Saturday 2 January, 2 bookings, overlap, Summer holidays". */
const spokenDay = (day, today, bookings, clash, off) => [asFullDate(day, today), bookings && count(bookings, 'booking', 'bookings'), clash && 'overlap', off && timeOffName(off)].filter(Boolean).join(', ');
/** What a block says, which can't be seen from its colour or where it is. */
function spoken(data, b) {
  const block = timeBlock(b), clashes = isActive(b) ? clashesWith(data.bookings, b).map(o => data.titleOf(o)) : [];
  return [data.titleOf(b), b.status !== 'CONFIRMED' && BOOKING_STATUSES[b.status], playingTimes(b), b.venue.trim(), isActive(b) && b.travelMinutes > 0 && `leave ${clock(b, block.leave)}`, clashes.length > 0 && `overlaps with ${asSentence(clashes)}`].filter(Boolean).join(', ');
}

// Hour by hour

/** How tall an hour is, and a line of words on a block. */
const HOUR = 48, LINE = 15;
/** How many overlaps a day names. More would leave no room for the hours. */
const MOST_SAID = 3;
const y = minutes => (minutes / 60) * HOUR;

function Hours({ first, count: n, slot, onSlot, onDay, onOpen }) {
  const { data, today, minute } = useHarpy(), box = useRef();
  const days = useMemo(() => [...Array(n).keys()].map(i => first + i).map(day => ({ day, strips: stripsOn(data.bookings, day), clashes: clashTimes(data.bookings, day), off: offOn(data.timeOff, day) })), [data, first, n]);
  const bars = barsIn(first, n, data.timeOff), under = 2 + Math.max(0, ...bars.map(b => b.lane + 1)), pairs = n === 1 ? clashingPairs(data.bookings, first) : [];
  // The same hours stay on show while turning from one week to the next.
  useLayoutEffect(() => { const it = box.current, head = it.firstElementChild.offsetHeight; it.scrollTop = (firstHour(days.flatMap(d => d.strips), (it.clientHeight - head) / HOUR) - 0.2) * HOUR; }, []);
  const pick = (e, day) => { if (e.target.closest('a')) return; const half = Math.floor(((e.clientY - e.currentTarget.getBoundingClientRect().top) / HOUR) * 2) * 30; onSlot({ day, minute: Math.min(DAY - 30, Math.max(0, half)) }); };
  return html`<div class=${cx('hours', n === 1 && 'one')} style=${{ '--days': n, '--hour': `${HOUR}px` }} ref=${box} tabindex="0" role="region" aria-label="Hours">
    <div class="heads">
      ${days.map((d, i) => html`<button type="button" class=${cx('dayhead', d.day === today && 'today')} style=${{ gridColumn: i + 2 }} disabled=${n === 1} onClick=${() => onDay(d.day)}
        aria-label=${spokenDay(d.day, today, d.strips.length, d.clashes.length > 0, d.off)}><small>${shortWeekday(d.day)}</small><b>${dateOf(d.day).day}</b></button>`)}
      ${bars.map(b => html`<${OffBar} key=${b.off.id} bar=${b} row=${b.lane + 2} column=${2} />`)}
      ${n > 1 && days.map((d, i) => d.clashes.length > 0 && html`<button type="button" class="chip-line overlap" style=${{ gridColumn: i + 2, gridRow: under }} onClick=${() => onDay(d.day)} aria-label=${`Bookings overlap on ${asFullDate(d.day, today)}`}><${Icon} name="warning" /><span>Overlap</span></button>`)}
      ${pairs.slice(0, MOST_SAID).map(([a, b], i) => html`<a class="overlap said" style=${{ gridRow: under + i }} href=${`#/booking/${a.id}`} onClick=${e => onOpen(e, a)}>${data.titleOf(a)} overlaps with ${data.titleOf(b)}</a>`)}
      ${pairs.length > MOST_SAID && html`<p class="overlap said" style=${{ gridRow: under + MOST_SAID }}>And ${count(pairs.length - MOST_SAID, 'more overlap', 'more overlaps')}</p>`}
    </div>
    <div class="grid">
      <div class="labels" aria-hidden="true">${[...Array(23).keys()].map(h => html`<span style=${{ top: `${y((h + 1) * 60)}px` }}>${asHour(h + 1)}</span>`)}</div>
      ${days.map(d => html`<div key=${d.day} class=${cx('column', d.day === today && 'today', d.off && 'off')} onClick=${e => pick(e, d.day)}>
        ${d.strips.map(s => html`<${Block} key=${s.booking.id} strip=${s} day=${d.day} onOpen=${onOpen} />`)}
        ${d.clashes.map(c => html`<i class="clash" style=${{ top: `${y(c.from)}px`, height: `${y(c.to - c.from)}px` }}></i>`)}
        ${slot?.day === d.day && html`<a class="slot" style=${{ top: `${y(slot.minute)}px` }} href=${`#/booking/new?date=${d.day}&start=${slot.minute}`} aria-label=${`Add a booking at ${asTime(slot.minute)}, ${asFullDate(d.day, today)}`}><${Icon} name="add" /><span>${briefTime(slot.minute)}</span></a>`}
        ${d.day === today && html`<i class="now" style=${{ top: `${y(minute)}px` }}></i>`}</div>`)}
    </div></div>`;
}
/** Time off, as a line across the days that it lasts. */
const OffBar = ({ bar, row, column }) => html`<a class=${cx('chip-line', 'timeoff', bar.startsBefore && 'before', bar.endsAfter && 'after')} style=${{ gridRow: row, gridColumn: `${column + bar.from} / ${column + bar.to + 1}` }} href="#/time-off" title=${`${timeOffName(bar.off)}, ${daysOf(bar.off)}`}><span>${timeOffName(bar.off)}</span></a>`;
/** A booking on the hours of a day: solid while playing, on a grey block from leaving home until getting back. */
function Block({ strip, day, onOpen }) {
  const { data } = useHarpy(), b = strip.booking, block = timeBlock(b), midnight = day * DAY, from = midnight + strip.from, to = midnight + strip.to;
  const within = at => Math.min(to, Math.max(from, at)), start = within(block.start), end = within(block.end), label = spoken(data, b), tall = Math.max(16, y(end - start) - 1), lines = Math.max(1, Math.floor((tall - 2) / LINE));
  return html`<a class=${cx('event', paintOf(b))} href=${`#/booking/${b.id}`} onClick=${e => onOpen(e, b)} title=${label} aria-label=${label}
    style=${{ top: `${y(strip.from)}px`, height: `${Math.max(16, y(strip.to - strip.from))}px`, left: `calc(${(strip.lane / strip.lanes) * 100}% + 1px)`, width: `calc(${100 / strip.lanes}% - 3px)` }}>
    ${b.travelMinutes > 0 && block.leave >= from && y(start - from) >= LINE + 2 && html`<small class="around">Leave ${clock(b, block.leave)}</small>`}
    ${end > start && html`<span class=${cx('play', lines < 2 && 'low')} style=${{ top: `${y(start - from)}px`, height: `${tall}px` }}><span class=${cx('says', lines < 3 && 'short')} style=${{ maxHeight: `${lines * LINE}px` }}>
      <b class="full">${data.titleOf(b)}</b><b class="brief">${briefTitle(data, b)}</b>${lines < 2 ? html`<span>, ${briefTime(block.start)}</span>` : html`<span>${briefTimes(block.start, block.end)}</span>
        ${b.status !== 'CONFIRMED' && html`<span class="roomy">${BOOKING_STATUSES[b.status]}</span>`}${b.venue.trim() && html`<span>${b.venue}</span>`}`}</span></span>`}
    ${b.travelMinutes > 0 && block.home <= to && y(to - end) >= LINE + 2 && html`<small class="around home">Home ${clock(b, block.home)}</small>`}</a>`;
}

// A month

const CHIP = 21, NUMBER = 32;
function Month({ first, onDay, onOpen }) {
  const { data, today } = useHarpy(), box = useRef(), [height, setHeight] = useState(0), last = monthEnd(first), weeks = [];
  for (let day = monday(first); day <= last; day += 7) weeks.push(day);
  useLayoutEffect(() => { const it = box.current, look = () => setHeight(it.clientHeight), watch = new ResizeObserver(look); look(); watch.observe(it); return () => watch.disconnect(); }, []);
  const tall = Math.max(NUMBER + 2 * CHIP + 6, height / weeks.length), room = Math.floor((tall - NUMBER - 4) / CHIP);
  return html`<div class="month"><div class="monthheads" aria-hidden="true">${[...Array(7).keys()].map(i => html`<small>${shortWeekday(weeks[0] + i)}</small>`)}</div>
    <div class="weeks" ref=${box}>${weeks.map(week => {
      const bars = barsIn(week, 7, data.timeOff), days = [...Array(7).keys()].map(i => ({ day: week + i, clash: clashTimes(data.bookings, week + i).length > 0, ...monthDay(week + i, i, bars, data.bookings, room) }));
      const fits = bar => { const cells = days.slice(bar.from, bar.to + 1).findIndex(d => !d.lines.some(l => l?.bar === bar)); return cells < 0 ? bar : { ...bar, to: bar.from + cells - 1, endsAfter: true }; };
      return html`<div class="monthweek" key=${week} style=${{ height: `${tall}px`, gridTemplateRows: `${NUMBER}px repeat(${room}, ${CHIP - 2}px)` }}>
        ${days.map((d, i) => html`<button type="button" class=${cx('cell', d.day === today && 'today', (d.day < first || d.day > last) && 'other', d.clash && 'clash')} style=${{ gridColumn: i + 1 }} onClick=${() => onDay(d.day)}
          aria-label=${spokenDay(d.day, today, data.bookings.filter(b => b.date === d.day && isActive(b)).length, d.clash, offOn(data.timeOff, d.day))}><b>${dateOf(d.day).day}</b></button>`)}
        ${bars.map(fits).filter(b => b.to >= b.from).map(b => html`<${OffBar} key=${b.off.id} bar=${b} row=${b.lane + 2} column=${1} />`)}
        ${days.map((d, i) => html`${d.lines.map((l, row) => l?.booking && html`<${MonthChip} key=${l.booking.id} booking=${l.booking} dim=${d.day < first || d.day > last} at=${{ gridColumn: i + 1, gridRow: row + 2 }} onOpen=${onOpen} />`)}
          ${d.more > 0 && html`<button type="button" class="more" style=${{ gridColumn: i + 1, gridRow: d.lines.length + 2 }} onClick=${() => onDay(d.day)} aria-label=${`${d.more} more on ${asFullDate(d.day, today)}`}>+${d.more}<span> more</span></button>`}`)}</div>`;
    })}</div></div>`;
}
function MonthChip({ booking: b, at, dim, onOpen }) {
  const { data } = useHarpy(), label = spoken(data, b);
  return html`<a class=${cx('chip-line', paintOf(b), dim && 'other')} style=${at} href=${`#/booking/${b.id}`} onClick=${e => onOpen(e, b)} title=${label} aria-label=${label}><span><span class="roomy">${briefTime(b.startMinute)} </span>${briefTitle(data, b)}</span></a>`;
}

// One after another

/** Every booking and time off from a day on. Earlier ones come a month at a time. */
function Schedule({ from, onEarlier, onOpen }) {
  const { data, today } = useHarpy(), days = useMemo(() => scheduleOf(data.bookings, data.timeOff, today), [data, today]), shown = days.filter(d => d.day >= from), before = days.findLast(d => d.day < from);
  return html`${before && html`<${Button} kind="plain" onClick=${() => onEarlier(monthStart(before.day))}>Show earlier<//>`}
    ${[...groupBy(shown, d => monthLabel(d.day))].map(([month, theirs]) => html`<div class="monthband" key=${month}><h2>${month}</h2></div>
      ${theirs.map(d => html`<div class="planned" key=${d.day}><h3 class=${cx('dayhead', d.day === today && 'today')} aria-label=${asFullDate(d.day, today)}><small>${shortWeekday(d.day)}</small><b>${dateOf(d.day).day}</b></h3><div>
        ${d.off.map(o => html`<a class="slab timeoff" key=${o.id} href="#/time-off"><b>${timeOffName(o)}</b><span>${daysOf(o)}</span></a>`)}
        ${d.bookings.map(b => html`<${Slab} key=${b.id} booking=${b} onOpen=${onOpen} />`)}
        ${!d.off.length && !d.bookings.length && html`<a class="nothing" href=${`#/booking/new?date=${d.day}`}>Nothing on. Add a booking.</a>`}</div></div>`)}`)}
    ${!data.bookings.some(b => b.date >= Math.max(from, today) && isActive(b)) && html`<${Empty} title=${from > today ? `Nothing booked from ${asLongDate(from)}` : 'No bookings coming up'} action=${{ label: 'Add booking', href: '#/booking/new' }}>Weddings, events and lessons you add will be listed here.<//>`}`;
}
function Slab({ booking: b, onOpen }) {
  const { data } = useHarpy(), block = timeBlock(b), clashes = isActive(b) ? clashesWith(data.bookings, b) : [];
  const around = !isActive(b) ? '' : b.travelMinutes > 0 ? `Leave ${clock(b, block.leave)}, home ${clock(b, block.home)}` : b.setupMinutes > 0 ? `Set up from ${clock(b, block.arrive)}` : '';
  return html`<a class=${cx('slab', paintOf(b))} href=${`#/booking/${b.id}`} onClick=${e => onOpen(e, b)}><b>${data.titleOf(b)}</b>${[b.status !== 'CONFIRMED' && BOOKING_STATUSES[b.status], playingTimes(b), b.venue.trim(), around].filter(Boolean).map(t => html`<span>${t}</span>`)}</a>
    ${clashes.length > 0 && html`<p class="overlap">Overlaps with ${asSentence(clashes.map(o => data.titleOf(o)))}</p>`}`;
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

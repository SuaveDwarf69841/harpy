/* One booking: its times, venue, client and money, the form for it, and its packing list. */
import { Button, Chips, Choice, Confirm, DateField, Dialog, Empty, Field, IconButton, KmField, Labelled, NumberIn, OtherField, Pair, Panel, Quiet, Row, Rows, Screen, SectionTitle, Suggestions, Switch, TimeField, cx, html, useDraft, useHarpy, useState } from '../ui.js';
import { DAY, asDuration, asFullDate, asKm, asLongDate, asMoney, asRelativeDate, asShortDate, count, distinct, yearOf } from '../formats.js';
import { BOOKING_STATUSES, BOOKING_TYPES, KINDS, ownWords, pastBookingTypes, typeName } from '../words.js';
import { formTotal, isUnbilled, stillOwed } from '../sums/billing.js';
import { packingProgress, usualItems, usualItemsMissing } from '../sums/attention.js';
import { cancelledDates, contractFor, missesDate, signedText } from '../sums/contracts.js';
import { setListSummary } from '../sums/music.js';
import { UNSAVED_CLIENT, describeFollowOn, followOn, takeCancelledOff, toSettle } from '../sums/settling.js';
import { again, atVenueOf, bookingForm, bookingProblem, bookingsFrom, clashesWith, clock, daySteps, daysOff, departure, isActive, laterInRun, newBooking, offOn, pastVenues, runChange, runOf, sameDrive, timeBlock, timeOffName, toTell, withBookingClient, withSameChange, withStart, withType } from '../sums/planning.js';
import { asDates } from '../sums/wording.js';
import { bookingLabel, deleteInvoice, nextPlace, reorder, saveBooking, saveInvoice } from '../actions.js';
import { Missing } from './missing.js';
import { ClashText, TimeOffDialog } from './calendar.js';
import { PaymentDialog } from './payment.js';
import { BillingButtons, ClientBasics, ClientPicker, ContactButtons, DELETED_NOTE, InvoiceRow, NEW_CLIENT, ReadyMessages, TellPanel, mapOf } from './parts.js';
import { NoteCard } from './people.js';

const things = b => (b.type === 'LESSON' ? 'lessons' : 'bookings');

export function Booking({ id }) {
  const { data, today, act } = useHarpy(), booking = data.booking(id);
  if (!booking) return html`<${Missing} />`;
  const run = runOf(data.bookings, booking), clashes = isActive(booking) ? clashesWith(data.bookings, booking) : [], words = ownWords(booking.type === 'OTHER', booking.otherType), told = toTell(data, today).find(t => t.changes.some(c => c.booking.id === id));
  const invoices = data.invoicesCovering(id), packing = packingProgress(data, id), charge = noCharge => act(s => s.put('bookings', { id, noCharge })), place = [booking.venue, booking.address].map(t => t.trim()).filter(Boolean).join(', ');
  const client = data.client(booking.clientId);
  return html`<${Screen} title="Booking" back="calendar" wide actions=${html`<${Button} icon="edit" href=${`#/booking/${id}/edit`}>Edit<//>`}>
    <div><h2 style="font: 500 34px/38px var(--serif)">${data.titleOf(booking)}</h2><p class="tempo">${asFullDate(booking.date, today)}</p>
      ${words && booking.title.trim() && html`<${Quiet}>${typeName(booking)}<//>`}
      ${run.length > 1 && html`<${Quiet}>${typeName(booking)} ${run.findIndex(b => b.id === id) + 1} of ${run.length}, until ${asShortDate(run.at(-1).date, today)}<//>`}</div>
    <div class="columns"><div>
      <${StatusField} booking=${booking} />
      ${told && html`<${TellPanel} item=${told} />`}
      <${Settling} booking=${booking} />
      <${Rows}>${clashes.map(o => { const steps = daySteps(o); return html`<${Row} key=${o.id} title=${`Overlaps with ${data.titleOf(o)}`} detail=${`Counting travel and setup, ${clock(o, steps[0].at)} to ${clock(o, steps.at(-1).at)}`} string="error" href=${`#/booking/${o.id}`} />`; })}<//>
      <${Panel}><${DayPlan} booking=${booking} /><//>
      ${(place || booking.accessNotes.trim()) && html`<${SectionTitle}>Where<//><${Panel}>
        ${booking.venue.trim() && html`<h3>${booking.venue}</h3>`}${booking.address.trim() && html`<p class="words-only">${booking.address}</p>`}<${Labelled} label="Getting the harp in">${booking.accessNotes}<//>
        ${place && html`<div class="buttons-row"><${Button} icon="place" href=${mapOf(place)}>Directions<//></div>`}<//>`}
      ${[booking.runningOrder, booking.dressCode, booking.notes].some(t => t.trim()) && html`<${SectionTitle}>On the day<//><${Panel}>
        <${Labelled} label="Running order">${booking.runningOrder}<//><${Labelled} label="Dress code">${booking.dressCode}<//><${Labelled} label="Notes">${booking.notes}<//><//>`}
      <${SectionTitle}>Get ready<//><${Rows}>
        <${Row} title=${booking.type === 'LESSON' ? 'Music' : 'Set list'} detail=${setListSummary(data, id)} href=${`#/set-list/${id}`} />
        <${Row} title="Packing list" detail=${packing.total ? packing.text : 'Nothing to pack yet'} href=${`#/packing/${id}`} /><//>
    </div><div>
      <${Lesson} booking=${booking} />
      <${SectionTitle}>Client<//>
      ${client ? html`<${Rows}><${Row} title=${client.name} detail=${[client.phone, client.email].filter(t => t.trim()).join('\n')} href=${`#/client/${client.id}`} /><${ReadyMessages} booking=${booking} /><//><${ContactButtons} client=${client} />`
        : html`<${Rows}><${Row} title="No client yet" detail="Add one to send a quote or invoice" href=${`#/booking/${id}/edit`} /><//>`}
      <${SectionTitle}>Money<//>
      ${invoices.length > 0 ? html`<${Rows}>${invoices.map(i => html`<${InvoiceRow} key=${i.id} invoice=${i} detail=${i.clientId !== booking.clientId && data.client(i.clientId) ? `${KINDS[i.kind]}, made out to ${data.client(i.clientId).name}` : undefined} />`)}<//>` : html`<${Quiet}>${booking.noCharge ? 'This one doesn’t need an invoice.' : 'No quote or invoice yet.'}<//>`}
      ${!booking.noCharge && html`<${BillingButtons} clientId=${booking.clientId} bookingId=${id} />`}
      ${booking.noCharge ? html`<${Button} kind="plain" onClick=${() => charge(0)}>Charge for it after all<//>` : !invoices.length && isUnbilled(data, booking) && html`<${Button} kind="plain" onClick=${() => charge(1)}>It doesn’t need an invoice<//>`}
      <${Rows}><${ContractRow} booking=${booking} /><${TripRow} booking=${booking} />
        <${Row} icon="again" title=${run.length > 1 ? `Add more ${things(booking)}` : 'Book again'} detail=${run.length > 1 ? 'Carries on from the last one in this run' : 'The same details on another day'} href=${`#/booking/new?again=${id}`} /><//>
    </div></div><//>`;
}
/** The day from leaving to getting home, hung on one string. */
export function DayPlan({ booking }) {
  const steps = daySteps(booking);
  return html`<div class="plan" style=${{ '--string': `var(--${booking.type.toLowerCase()})` }}>${steps.map((s, i) => { const last = i === steps.length - 1 && 'last'; return html`
    <time>${clock(booking, s.at)}</time><span class=${cx('knot', s.playing && 'playing', last)}></span><div class=${cx(last, !s.length && 'gap')}>${s.label}${s.length && html`<small>${s.length}</small>`}</div>`; })}</div>`;
}
/** Cancelling or confirming a booking in a run can take the later ones with it. */
function StatusField({ booking }) {
  const { data, today, act } = useHarpy(), [asked, setAsked] = useState(null), after = status => ({ ...booking, status });
  const change = (status, wholeRun) => { setAsked(null); act(s => saveBooking(s, data, bookingForm(after(status)), today, { wholeRun })); };
  return html`<${Choice} label="Status" value=${booking.status} choices=${BOOKING_STATUSES} onChange=${to => (runChange(data.bookings, booking, after(to)).count > 0 ? setAsked(to) : change(to, false))} />
    ${asked && html`<${ChangeRunDialog} booking=${booking} change=${runChange(data.bookings, booking, after(asked))} cancelling=${asked === 'CANCELLED'} onOne=${() => change(asked, false)} onLater=${() => change(asked, true)} onClose=${() => setAsked(null)} />`}`;
}
/** Asks whether a change is for one booking or for the later ones in its run too. */
const RunDialog = ({ title, later, onOne, onLater, onClose, no = 'Cancel', children }) => html`<${Dialog} title=${title} onClose=${onClose} buttons=${html`
  <${Button} kind="plain" onClick=${onClose}>${no}<//><${Button} onClick=${onOne}>Only this one<//><${Button} kind="main" onClick=${onLater}>This and ${later} later<//>`}>${children}<//>`;
function ChangeRunDialog({ booking, change, cancelling, ...rest }) {
  // "Cancel" would look like a way to call it off.
  if (cancelling) return html`<${RunDialog} ...${rest} title=${`Cancel the later ${things(booking)} too?`} later=${change.count} no="Keep it"><p>You can call off the rest of this run as well, or only this one.</p><//>`;
  return html`<${RunDialog} ...${rest} title=${`Change the later ${things(booking)} too?`} later=${change.count}><p>The same change can be made to the rest of this run. Any you’ve changed on their own keep their own details.</p>
    ${change.newClashes > 0 && html`<p>${change.newClashes === 1 ? 'One' : change.newClashes} of them would then overlap with something else you have on.</p>`}<//>`;
}
/** Whose lesson it is, and the notes from it. Before the lesson, what they were asked to practise. */
function Lesson({ booking }) {
  const { data, today } = useHarpy();
  if (booking.type !== 'LESSON') return null;
  const student = data.student(booking.studentId), notes = student ? data.notesFor(student.id) : [], note = notes.find(n => n.bookingId === booking.id), before = !note && notes.find(n => n.date < booking.date && n.practice.trim());
  return html`<${SectionTitle}>Student<//><${Rows}>${student ? html`<${Row} title=${student.name} detail=${student.level} href=${`#/student/${student.id}`} />
      ${!note && isActive(booking) && booking.date <= today && html`<${Row} title="Add lesson notes" detail="What you covered, and what to practise" href=${`#/note/new?student=${student.id}&booking=${booking.id}`} />`}`
    : html`<${Row} title="No student chosen" detail="Choose one to keep notes on their progress" href=${`#/booking/${booking.id}/edit`} />`}<//>
    ${note && html`<${NoteCard} note=${note} />`}${before && html`<${Panel}><${Labelled} label=${`Practice set on ${asShortDate(before.date, today)}`}>${before.practice}<//><//>`}`;
}
function ContractRow({ booking }) {
  const { data, today } = useHarpy(), contract = contractFor(data, booking.id), client = data.client(booking.clientId);
  if (!contract) {
    if (!client || booking.type === 'LESSON' || booking.date < today || !isActive(booking)) return null;
    return html`<${Row} icon="contract" title="Contract" detail=${`Write one for ${client.name} to sign`} href=${`#/contract/new?booking=${booking.id}`} />`;
  }
  const detail = contract.bookingId === booking.id && missesDate(data, contract, today) ? `Doesn’t mention ${asLongDate(booking.date)}` : cancelledDates(data, contract, today).length ? 'Still gives a day that’s cancelled' : contract.status === 'SIGNED' ? signedText(contract) : 'Ready to be signed';
  return html`<${Row} icon="contract" title="Contract" detail=${detail} under=${{ DRAFT: 'Not signed', SIGNED: 'Signed', CANCELLED: 'Cancelled' }[contract.status]} href=${`#/contract/${contract.id}`} />`;
}
/** The drive counts towards the tax claim only once it is in the trip log. What is logged stays when a booking is called off, as they may have set out. */
function TripRow({ booking }) {
  const { data, today } = useHarpy(), trips = data.trips.filter(t => t.bookingId === booking.id);
  const on = isActive(booking), day = logged => (logged === booking.date ? undefined : asLongDate(logged)), hours = data.homeHours.filter(h => h.bookingId === booking.id && h.minutes > 0 && (!on || h.date !== booking.date));
  const same = on ? sameDrive(data, booking).map(b => b.id) : [], shared = !trips.length && data.trips.find(t => same.includes(t.bookingId));
  return html`${trips.map(t => html`<${Row} key=${t.id} icon="car" title="Drive logged" detail=${on ? day(t.date) : 'Still in your trip log. Delete it if you didn’t go.'} trailing=${asKm(t.kmTenths)} href=${`#/trip/${t.id}`} />`)}
    ${hours.map(h => html`<${Row} key=${h.id} icon="clock" title="Counted as time at home" detail=${on ? day(h.date) : 'Still in your hours at home. Delete it if you didn’t teach.'} trailing=${asDuration(h.minutes)} href=${`#/home-hours?year=${yearOf(h.date)}`} />`)}
    ${shared && html`<${Row} icon="car" title="Drive logged" detail=${`With ${data.titleOf(data.booking(shared.bookingId))}, on the same visit`} trailing=${asKm(shared.kmTenths)} href=${`#/trip/${shared.id}`} />`}
    ${on && !trips.length && !shared && booking.date <= today && html`<${Row} icon="car" title="Log the drive" detail=${booking.returnKmTenths > 0 ? `${asKm(booking.returnKmTenths)} return, for your tax records` : 'For your tax records'} href=${`#/trip/new?booking=${booking.id}`} />`}`;
}

/** Everything left over from a cancelled booking, each with a button to settle it. */
function Settling({ booking }) {
  const { data, today, act, remove, go } = useHarpy(), [refunding, setRefunding] = useState(null), steps = toSettle(data, booking, today);
  if (!steps.length) return null;
  const Step = ({ title, href, action, onAction, other, children }) => html`<${Panel}><a href=${`#/${href}`}><b>${title}</b></a><p class="quiet">${children}</p>
    <div class="buttons-row end">${other}<${Button} kind="plain" onClick=${onAction}>${action}<//></div><//>`;
  const mark = (invoice, status) => act(s => s.put('invoices', { ...invoice, status }));
  // A second booking would look as if nobody had been charged for it.
  const still = steps.map(s => s.document?.invoice).find(i => i?.kind === 'INVOICE' && i.status !== 'VOID'), newDay = `booking/${booking.id}/edit?again=${booking.id}`;
  return html`<${SectionTitle}>Now it’s cancelled<//>${still && html`<${Step} title=${booking.type === 'LESSON' ? 'Making it up another day?' : 'Only moving to another day?'} href=${newDay} action="Choose a day" onAction=${() => go(newDay)}>
    Give this one its new day instead of adding another booking, and ${still.number} goes on charging for it.<//>`}${steps.map(({ what, document, contract }) => {
    const invoice = document?.invoice, href = invoice && `invoice/${invoice.id}`;
    if (what === 'OWED') return html`<${Step} title=${stillOwed(document)} href=${href} action="Void it" onAction=${() => mark(invoice, 'VOID')}>Void it if they no longer have to pay. Leave it if you’re charging them for cancelling.<//>`;
    if (what === 'DRAFT') return html`<${Step} title=${`${invoice.number} was never sent`} href=${href} action="Delete it" onAction=${() => remove(`Invoice ${invoice.number}`, s => deleteInvoice(s, invoice))}>Delete it, unless you’re charging them for cancelling.<//>`;
    if (what === 'QUOTE') return html`<${Step} title=${`${invoice.number} is still open`} href=${href} action="Close it" onAction=${() => mark(invoice, 'DECLINED')}>Close it, so that Harpy stops waiting for an answer.<//>`;
    if (what === 'CONTRACT') return html`<${Step} title="The contract is still signed" href=${`contract/${contract.id}`} action="Mark as cancelled" onAction=${() => act(s => s.put('contracts', { ...contract, status: 'CANCELLED' }))}>It stays in your records if you mark it as cancelled.<//>`;
    if (what === 'PAID') {
      const isVoid = invoice.status === 'VOID';
      return html`<${Step} title=${`They’ve paid you ${asMoney(document.paidCents)}`} href=${href} action="Record a refund" onAction=${() => setRefunding(document)} other=${!isVoid && html`<${Button} kind="plain" onClick=${() => mark(invoice, 'VOID')}>Void it and keep the credit<//>`}>
        If you’re keeping it, there’s nothing to do: it counts as income. If you give any back, record it here. ${isVoid ? 'Harpy also offers it on their other invoices.' : `You can also void ${invoice.number} and put the money towards another invoice.`}<//>`;
    }
    // A holiday often takes several off the same invoice.
    const covered = data.bookingsOn(invoice.id), off = covered.filter(b => !isActive(b)), { form, contracts } = takeCancelledOff(data, invoice);
    return html`<${Step} title=${`${invoice.number} ${invoice.kind === 'QUOTE' ? 'is' : 'charges'} for this one too`} href=${href} action=${off.length > 1 ? `Take the ${off.length} off` : 'Take it off'} onAction=${async () => {
      // With lines the harpist wrote by hand, only they can say what comes off.
      const byHand = formTotal(form) === document.totalCents, { done } = await act(s => { contracts.forEach(c => s.put('contracts', c)); saveInvoice(s, data, form); });
      if (done && (byHand || invoice.status === 'SENT')) go(byHand ? `invoice/${invoice.id}/edit` : href);
    }}>It covers ${covered.length} bookings${off.length > 1 ? `, and ${off.length} are cancelled. You can take those off and leave the rest.` : '. You can take this one off and leave the rest.'}${invoice.status === 'SENT' ? ' You’ve already sent it, so your client then needs the new one.' : ''}${contracts.some(c => c.status === 'DRAFT') ? ' The contract isn’t signed yet, so it changes to match.' : ''}<//>`;
  })}${refunding && html`<${PaymentDialog} summary=${refunding} refund onClose=${() => setRefunding(null)} />`}`;
}

// The form

const NEW_STUDENT = 'new';
/** A new booking may start with a day, client or student, or be more like an earlier one. One that is more like itself was called off and gets a new day. */
export function EditBooking({ id, date, client, student, again: like }) {
  const { data, today, finish, remove } = useHarpy(), stored = data.booking(id), [tried, setTried] = useState(false), [asking, setAsking] = useState(false), [matching, setMatching] = useState(null), [deleting, setDeleting] = useState(false), newDay = Boolean(id) && like === id;
  const [form, edit] = useDraft(() => {
    if (id) return stored && (newDay ? bookingForm({ ...stored, status: 'CONFIRMED' }, { needsDate: true }) : bookingForm(stored));
    if (data.booking(like)) return again(data.bookings, data.booking(like), today);
    const of = data.student(student), fresh = newBooking(data.settings, date ? Number(date) : today, of?.clientId ?? client ?? null);
    return bookingForm(of ? { ...withType(fresh, 'LESSON', data.settings), studentId: of.id } : fresh, { needsDate: !date });
  }, stored);
  if (id && !stored) return html`<${Missing} />`;
  const { booking } = form, set = change => edit({ booking: { ...booking, ...change } }), put = next => edit({ booking: next }), problem = bookingProblem(form), lesson = booking.type === 'LESSON', runs = id ? runChange(data.bookings, stored, booking) : { count: 0 };
  const follow = wholeRun => {
    if (!id) return { size: 0 };
    const after = form.newClient ? { ...booking, clientId: UNSAVED_CLIENT } : booking;
    return followOn(data, [[stored, after], ...(wholeRun ? laterInRun(data.bookings, stored).map(b => [b, withSameChange(b, stored, after)]) : [])], today, form.newClient);
  };
  const save = (wholeRun = null, match = null) => {
    setTried(true);
    if (problem) return;
    if (wholeRun === null && !newDay && runs.count > 0) return setAsking(true);
    const more = follow(wholeRun === true);
    if (match === null && more.size) return setMatching(wholeRun === true);
    finish(s => saveBooking(s, data, form, today, { wholeRun: wholeRun === true, follow: match ? more : null }), id ? null : made => `booking/${made}`, id ? `booking/${id}` : 'calendar');
  };
  const all = bookingsFrom(form, data.timeOff), clashes = form.needsDate || !isActive(booking) ? [] : distinct(all.flatMap(b => clashesWith(data.bookings, b))), off = form.needsDate || !isActive(booking) ? [] : all.map(b => offOn(data.timeOff, b.date)).filter(Boolean);
  const venues = pastVenues(data.bookings.filter(b => b.id !== id), booking.venue).filter(b => b.venue.trim() !== booking.venue || (!booking.address.trim() && b.address.trim()));
  const { newClient, newStudent } = form, called = (lesson && newStudent?.trim()) || newClient?.name.trim(), title = called ? `${typeName(booking)}, ${called}` : data.titleOf({ ...booking, title: '', studentId: lesson ? booking.studentId : null });
  const deleteThese = gone => { setDeleting(false); remove(gone.length === 1 ? `Booking, ${bookingLabel(data, stored, today)}` : `${gone.length} bookings, ${data.titleOf(stored)}`, s => gone.forEach(b => s.remove('bookings', b.id)), 'calendar'); };
  const later = id ? laterInRun(data.bookings, stored) : [], kept = `Packing lists and set lists go too. Quotes, invoices, lesson notes and logged trips are kept. If it was called off, you can mark it as cancelled instead. ${DELETED_NOTE}`;
  return html`<${Screen} title=${newDay ? 'Choose another day' : id ? 'Edit booking' : 'New booking'} back=${id ? `booking/${id}` : 'calendar'} save=${{ label: id ? 'Save' : form.everyWeeks > 0 ? `Add ${form.times} bookings` : 'Add booking', run: () => save(), problem: tried && problem }}>
    <${Chips} label="Kind of booking" value=${booking.type} choices=${BOOKING_TYPES} onChange=${type => put(id ? { ...booking, type } : withType(booking, type, data.settings))} />
    ${booking.type === 'OTHER' && html`<${OtherField} label="What kind of booking" value=${booking.otherType} onChange=${otherType => set({ otherType })} past=${pastBookingTypes(data)} example="a recording session" capitals="none" />`}
    <${ClientPart} form=${form} edit=${edit} tried=${tried} />
    ${lesson && (booking.clientId || newClient) && html`<${Choice} label="Student" value=${newStudent !== null ? NEW_STUDENT : booking.studentId} choices=${[[null, 'No student chosen'], ...data.studentsOf(booking.clientId).map(s => [s.id, s.name]), [NEW_STUDENT, 'Add a student']]}
        onChange=${s => edit({ booking: { ...booking, studentId: s === NEW_STUDENT ? null : s }, newStudent: s === NEW_STUDENT ? '' : null })} />
      ${newStudent !== null && html`<${Field} label="Student’s name" capitals="words" value=${newStudent} onChange=${n => edit({ newStudent: n })} help="Use the client’s own name if the lessons are for them" error=${tried && !newStudent.trim() && 'Add the student’s name.'} />`}`}
    <${Field} label="Name for this booking (optional)" value=${booking.title} onChange=${t => set({ title: t })} help=${booking.title.trim() ? '' : `Leave empty to call it “${title}”`} />
    ${id ? html`<${Choice} label="Status" value=${booking.status} choices=${BOOKING_STATUSES} onChange=${status => set({ status })} />` : html`<div class="lines"><b>Is it definite?</b>
      <${Chips} label="Is it definite?" value=${booking.status} choices=${{ ENQUIRY: 'Only an enquiry', CONFIRMED: 'Confirmed' }} onChange=${status => set({ status })} />
      <${Quiet}>${booking.status === 'ENQUIRY' ? 'Harpy keeps the time in your calendar, and reminds you if it goes quiet.' : 'Harpy helps you pack, get away on time and send the invoice.'}<//></div>`}
    <${SectionTitle}>When<//>
    <${DateField} label="Date" day=${form.needsDate ? null : booking.date} help=${form.needsDate ? 'Not chosen yet' : undefined} onChange=${d => edit({ booking: { ...booking, date: d }, needsDate: false })} />
    <${Pair}><${TimeField} label="Start" minute=${booking.startMinute} onChange=${m => put(withStart(booking, m))} /><${TimeField} label="Finish" minute=${booking.endMinute} onChange=${endMinute => set({ endMinute })} /><//>
    ${!id && html`<${Repeat} form=${form} edit=${edit} />`}
    <${SectionTitle}>Where<//>
    <${Field} label="Venue" capitals="words" value=${booking.venue} onChange=${venue => set({ venue })} />
    ${venues.length > 0 && html`<div class="lines"><${Quiet}>Played here before? Choose it to fill in the address and travel.<//><${Suggestions} words=${venues.map(b => b.venue)} onPick=${v => put(atVenueOf(booking, venues.find(b => b.venue === v)))} /></div>`}
    <${Field} label="Address" lines=${2} capitals="words" value=${booking.address} onChange=${address => set({ address })} />
    <${Field} label="Getting the harp in" lines=${2} value=${booking.accessNotes} onChange=${accessNotes => set({ accessNotes })} help="Stairs, lifts, parking, and shade if you play outside" />
    <${SectionTitle}>Travel and setup<//>
    <${Pair}><${NumberIn} label="Travel, one way" suffix="min" most=${1440} value=${booking.travelMinutes} onChange=${travelMinutes => set({ travelMinutes })} /><${NumberIn} label="Setup" suffix="min" most=${1440} value=${booking.setupMinutes} onChange=${setupMinutes => set({ setupMinutes })} /><//>
    <${KmField} label="Return trip" tenths=${booking.returnKmTenths} onChange=${returnKmTenths => set({ returnKmTenths })} help="Used for travel fees and your trip log" />
    <${Panel}><${DayPlan} booking=${booking} /><${ClashText} clashes=${clashes} />
      ${off.length > 0 && html`<p class="warning">${form.everyWeeks === 0 || id ? 'This is in your time off' : `${off.length} of these are in your time off`}${timeOffName(off[0]) === 'Time off' ? '.' : `, ${timeOffName(off[0])}.`}</p>`}<//>
    <${SectionTitle}>On the day<//>
    ${(!lesson || booking.runningOrder.trim()) && html`<${Field} label="Running order" lines=${4} value=${booking.runningOrder} onChange=${runningOrder => set({ runningOrder })} help="Such as 3:30 pm processional" />`}
    ${(!lesson || booking.dressCode.trim()) && html`<${Field} label="Dress code" value=${booking.dressCode} onChange=${dressCode => set({ dressCode })} />`}
    <${Field} label="Notes" lines=${3} value=${booking.notes} onChange=${notes => set({ notes })} />
    ${id && html`<${Button} kind="danger plain" icon="delete" onClick=${() => setDeleting(true)}>Delete booking<//>`}
    ${asking && html`<${ChangeRunDialog} booking=${booking} change=${runs} cancelling=${isActive(stored) && !isActive(booking)} onOne=${() => { setAsking(false); save(false); }} onLater=${() => { setAsking(false); save(true); }} onClose=${() => setAsking(false)} />`}
    ${matching !== null && html`<${FollowOnDialog} change=${follow(matching)} onClose=${() => setMatching(null)} onAnswer=${yes => { const w = matching; setMatching(null); save(w, yes); }} />`}
    ${deleting && (later.length ? html`<${RunDialog} title=${`Delete which ${things(stored)}?`} later=${later.length} onOne=${() => deleteThese([stored])} onLater=${() => deleteThese([...later, stored])} onClose=${() => setDeleting(false)}><p>${kept}</p><//>`
      : html`<${Confirm} title="Delete this booking?" yes="Delete" danger onClose=${() => setDeleting(false)} onYes=${() => deleteThese([stored])}>${kept}<//>`)}
  <//>`;
}
/** For invoices and contracts that were written for the old day or details. */
function FollowOnDialog({ change, onAnswer, onClose }) {
  const { data } = useHarpy(), one = change.size === 1;
  return html`<${Dialog} title=${one ? 'Change this too?' : 'Change these too?'} onClose=${onClose} buttons=${html`<${Button} kind="plain" onClick=${() => onAnswer(false)}>${one ? 'Leave it' : 'Leave them'}<//><${Button} kind="main" onClick=${() => onAnswer(true)}>${one ? 'Change it' : 'Change them'}<//>`}>
    ${describeFollowOn(data, change).map(t => html`<p>${t}</p>`)}<//>`;
}
function ClientPart({ form, edit, tried }) {
  const { data } = useHarpy(), [picking, setPicking] = useState(false), chosen = data.client(form.booking.clientId), { newClient } = form;
  return html`<${SectionTitle} action=${newClient && html`<${Button} kind="plain" onClick=${() => setPicking(true)}>Choose another<//>`}>Client<//>
    ${newClient ? html`<${ClientBasics} client=${newClient} onChange=${more => edit({ newClient: { ...newClient, ...more } })} nameError=${tried && !newClient.name.trim() && 'Add a name so you can find them again.'} />`
      : html`<${Rows}><${Row} icon="people" title=${chosen?.name ?? 'Choose a client'} detail=${chosen ? 'Change' : 'Or add a new one'} onClick=${() => setPicking(true)} /><//>`}
    ${picking && html`<${ClientPicker} students=${data.students} onClose=${() => setPicking(false)} onPick=${c => { edit(withBookingClient(form, c?.id ?? null, data.students)); setPicking(false); }}
      onNew=${name => { edit({ ...withBookingClient(form, null, []), newClient: { ...NEW_CLIENT, name } }); setPicking(false); }} />`}`;
}
function Repeat({ form, edit }) {
  const { data, today } = useHarpy(), [adding, setAdding] = useState(false), skipped = form.needsDate ? [] : daysOff(form, data.timeOff), names = distinct(skipped.map(d => timeOffName(offOn(data.timeOff, d))));
  return html`<${Choice} label="Repeats" value=${form.everyWeeks} choices=${[[0, 'Doesn’t repeat'], [1, 'Every week'], [2, 'Every 2 weeks'], [4, 'Every 4 weeks']]} onChange=${everyWeeks => edit({ everyWeeks })} />
    ${form.everyWeeks > 0 && html`<${NumberIn} label="How many bookings" value=${form.times} least=${2} most=${52} onChange=${times => edit({ times })} />
      <${Quiet}>${form.needsDate ? '' : `The last one is on ${asShortDate(bookingsFrom(form, data.timeOff).at(-1).date, today)}. `}You can change or cancel one on its own, or all the later ones together.<//>
      ${skipped.length > 0 && html`<${Switch} label="Skip my time off" on=${form.skipTimeOff} onChange=${on => edit({ skipTimeOff: Boolean(on) })} help=${`${form.skipTimeOff ? 'Nothing on' : 'Includes'} ${asDates(skipped)} (${names.join(', ')})`} />`}
      <${Button} kind="plain" onClick=${() => setAdding(true)}>Add holidays to skip<//>
      ${adding && html`<${TimeOffDialog} start=${form.needsDate ? today : form.booking.date} onClose=${() => setAdding(false)} />`}`}`;
}

// Packing

/** Up and down, for lists in an order of their own. */
export const Moves = ({ rows, i, table, name }) => {
  const { act } = useHarpy(), move = to => { const next = [...rows]; next.splice(to, 0, ...next.splice(i, 1)); act(s => reorder(s, table, next)); };
  return html`<span class="moves">${i > 0 && html`<${IconButton} icon="up" label=${`Move ${name} up`} onClick=${() => move(i - 1)} />`}${i < rows.length - 1 && html`<${IconButton} icon="down" label=${`Move ${name} down`} onClick=${() => move(i + 1)} />`}</span>`;
};
export function Packing({ id }) {
  const { data, today, minute, act, remove } = useHarpy(), booking = data.booking(id), [editing, setEditing] = useState(false), [asking, setAsking] = useState(false), [text, setText] = useState('');
  if (!booking) return html`<${Missing} />`;
  const items = data.packingFor(id), progress = packingProgress(data, id), missing = usualItemsMissing(data, id), played = timeBlock(booking).start < today * DAY + minute;
  const add = labels => act(s => { const from = nextPlace(items); labels.forEach((label, i) => s.put('packing_items', { bookingId: id, label, packed: 0, position: from + i })); });
  const typed = e => { e.preventDefault(); if (text.trim()) { add([text.trim()]); setText(''); } };
  return html`<${Screen} title="Packing list" back=${`booking/${id}`} actions=${items.length > 0 && html`<${Button} kind="plain" onClick=${() => setEditing(!editing)}>${editing ? 'Done' : 'Edit list'}<//>`}>
    <${Panel}><h3>${data.titleOf(booking)}</h3><${Quiet}>${booking.date < today ? asRelativeDate(booking.date, today) : departure(booking, today)}<//>
      ${items.length > 0 && html`<b class=${progress.isDone ? 'good' : ''}>${progress.text}</b><progress max=${progress.total} value=${progress.packed} aria-label="Packed"></progress>`}<//>
    ${!items.length && html`<${Empty} title="Nothing on this list yet" action=${missing.length > 0 && { label: 'Use my usual list', run: () => add(missing) }}>Add what you need for this booking, or start with your usual list.<//>`}
    <div class="rows">${items.map((item, i) => (editing ? html`<div class="row" key=${item.id}><span class="words"><b>${item.label}</b></span><${Moves} rows=${items} i=${i} table="packing_items" name=${item.label} /><${IconButton} icon="close" label=${`Remove ${item.label}`} onClick=${() => remove(`Packing, ${item.label}`, s => s.remove('packing_items', item.id))} /></div>`
      : html`<label class=${cx('row', item.packed && 'packed')} key=${item.id}><input class="tick" type="checkbox" checked=${Boolean(item.packed)} onChange=${e => act(s => s.put('packing_items', { id: item.id, packed: e.target.checked ? 1 : 0 }))} /><span class="words"><b>${item.label}</b></span></label>`))}</div>
    <form class="buttons-row" onSubmit=${typed}><div style="flex: 1"><${Field} label="Add an item" value=${text} onChange=${setText} /></div><button class="btn tonal">Add</button></form>
    ${editing && items.length > 0 ? html`${missing.length > 0 && html`<${Button} kind="plain" onClick=${() => add(missing)}>Add ${missing.length} missing from my usual list<//>`}
        ${items.map(i => i.label).join('\n') !== usualItems(data.settings).join('\n') && html`<${Button} kind="plain" onClick=${() => setAsking(true)}>Make this my usual list<//>`}<${Quiet}>Changes here are for this booking only.<//>`
      : items.some(i => i.packed) && html`<${Button} kind="plain" onClick=${() => act(s => items.forEach(i => s.put('packing_items', { id: i.id, packed: 0 })))}>${played ? 'Tick it all off again for the trip home' : 'Untick everything'}<//>`}
    ${asking && html`<${Confirm} title="Make this your usual list?" yes="Make usual" onClose=${() => setAsking(false)} onYes=${() => { setAsking(false); act(s => s.put('settings', { id: 1, packingTemplate: items.map(i => i.label).join('\n') }), 'That’s your usual list now'); }}>
      New bookings will start with these ${count(items.length, 'item', 'items')} in place of your usual list. Lists you already have won’t change.<//>`}<//>`;
}

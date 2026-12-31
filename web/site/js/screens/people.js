/* Clients, and the students who come with them, with their lesson notes. */
import { Button, Chips, DateField, DeleteButton, Empty, Fact, Field, FirstFew, Labelled, MoneyField, Panel, Quiet, Row, Rows, Screen, SearchBox, SectionTitle, html, useCopy, useDraft, useHarpy, useState } from '../ui.js';
import { asFullDate, asLongDate, asMoney, asRelativeDate, asShortDate, asTime, filled, sorted, upper } from '../formats.js';
import { KINDS, abnProblem, spacedAbn, typeInSentence, typeName } from '../words.js';
import { greeting } from '../data.js';
import { creditsFor, invoicesOf, isOwedCredit, lessonsToBill, madeOutToOthers, owedBy, taughtAtOldPrice } from '../sums/billing.js';
import { allBookingsOf, canDeleteClient, hasBusinessDetails, otherClient, worksFor } from '../sums/clients.js';
import { isActive, lessonCount, notOver, startOf, upcoming } from '../sums/planning.js';
import { asDates } from '../sums/wording.js';
import { deleteStudent, trimmed, trimmedClient } from '../actions.js';
import { Missing } from './missing.js';
import { CreditRow } from './payment.js';
import { BillingButtons, BookingRow, ClientBasics, ContactButtons, DELETED_NOTE, InvoiceRow, NEW_CLIENT, mapOf, matching } from './parts.js';

const nextOf = (bookings, today, minute) => notOver(upcoming(bookings, today), today, minute)[0];
let search = '';

export function Clients() {
  const { data, today, minute, go } = useHarpy(), [text, setText] = useState(search), [teaching, setTeaching] = useState(false), students = data.students.filter(s => s.name.toLowerCase().includes(text.trim().toLowerCase())), shown = matching(data.clients, text, data.students);
  const type = t => { search = t; setText(t); };
  return html`<${Screen} title="Clients" back="home" add=${{ label: 'Add client', run: () => go('client/new') }}>
    ${!data.clients.length ? html`<${Empty} title="No clients yet">Add the people who book you, and their bookings and invoices will be kept together here.<//>` : html`
      ${data.students.length > 0 && html`<${Chips} label="Show" value=${teaching} choices=${[[false, 'Clients'], [true, 'Students']]} onChange=${setTeaching} />`}
      <${SearchBox} hint=${teaching ? 'Search by name' : 'Search by name, phone or email'} value=${text} onChange=${type} />
      ${teaching ? (students.length ? html`<${Rows}>${students.map(s => html`<${StudentRow} key=${s.id} student=${s} />`)}<//>` : html`<${Empty} title="No match">No student has “${text.trim()}” in their name.<//>`)
        : shown.length ? html`<${Rows}>${shown.map(c => {
          const next = nextOf(allBookingsOf(data, c.id), today, minute), owed = owedBy(data, c.id, today);
          return html`<${Row} key=${c.id} title=${c.name} detail=${filled([worksFor(c), next ? `${asRelativeDate(next.date, today)}, ${typeInSentence(next)}` : c.phone.trim() || c.email]).join('\n')} trailing=${owed > 0 && asMoney(owed)} under=${owed > 0 && 'Owing'} tone="warning" href=${`#/client/${c.id}`} />`;
        })}<//>` : html`<${Empty} title="No match">No client has “${text.trim()}” in their name, phone or email.<//>`}`}<//>`;
}
export function Client({ id }) {
  const { data, today } = useHarpy(), client = data.client(id);
  if (!client) return html`<${Missing} />`;
  const bookings = allBookingsOf(data, id), ahead = upcoming(bookings, today), coming = new Set(ahead), past = sorted(bookings.filter(b => !coming.has(b)), b => -startOf(b)), invoices = invoicesOf(data, id, today), others = madeOutToOthers(data, id), students = data.studentsOf(id), owed = owedBy(data, id, today);
  // The client's own name is already at the top of the screen.
  const row = b => html`<${BookingRow} key=${b.id} booking=${b} title=${b.title.trim() || [typeName(b), data.student(b.studentId)?.name].filter(Boolean).join(', ')} detail=${filled([b.venue, otherClient(data, b, id)]).join('\n')} />`, which = past.some(b => !isActive(b)) ? 'past and cancelled' : 'past';
  return html`<${Screen} title=${client.name} back="clients" wide actions=${html`<${Button} icon="edit" href=${`#/client/${id}/edit`}>Edit<//>`}><div class="columns"><div>
      <${SectionTitle} action=${html`<${Button} kind="plain" href=${`#/booking/new?client=${id}`}>Add booking<//>`}>Bookings<//>
      ${!bookings.length && html`<${Quiet}>No bookings yet.<//>`}
      <${FirstFew} items=${ahead} more=${`Show all ${ahead.length} coming up`}>${row}<//>
      ${past.length > 0 && html`${ahead.length > 0 && html`<${SectionTitle}>${upper(which)} bookings<//>`}<${FirstFew} items=${past} more=${`Show all ${past.length} ${which} bookings`}>${row}<//>`}
      <${SectionTitle}>Quotes and invoices<//>
      <${Rows}><${LessonsToBillRow} clientId=${id} /><${CreditRows} clientId=${id} /><//>
      ${owed > 0 && html`<${Panel}><${Fact} strong label="Still owed to you" value=${asMoney(owed)} /><//>`}
      ${!invoices.length && !others.length && html`<${Quiet}>No quotes or invoices yet.<//>`}<${FirstFew} items=${invoices} more=${`Show all ${invoices.length}`}>${i => html`<${InvoiceRow} key=${i.id} invoice=${i} />`}<//>
      <${FirstFew} items=${others} more=${`Show all ${others.length} made out to others`}>${i => html`<${InvoiceRow} key=${i.id} invoice=${i} detail=${`${KINDS[i.kind]}, made out to ${data.client(i.clientId)?.name ?? ''}`} />`}<//>
      <${BillingButtons} clientId=${id} />
    </div><div>
      <${ContactButtons} client=${client} />
      <${Panel}>${[client.greetingName, client.phone, client.email, client.address, client.notes].every(t => !t.trim()) && html`<${Quiet}>No contact details yet.<//>`}
        <${Labelled} label="Called">${client.greetingName}<//><${Labelled} label="Phone">${client.phone}<//><${Labelled} label="Email">${client.email}<//><${Labelled} label="Address">${client.address}<//><${Labelled} label="Notes">${client.notes}<//>
        ${client.address.trim() && html`<div class="buttons-row"><${Button} icon="place" href=${mapOf(client.address)}>Directions<//></div>`}<//>
      ${hasBusinessDetails(client) && html`<${SectionTitle}>Business details<//><${Panel}><${Labelled} label="Business name">${client.businessName}<//><${Labelled} label="ABN">${spacedAbn(client.abn)}<//>
        <${Labelled} label="Email for invoices">${client.invoiceEmail}<//><${Labelled} label="Address for invoices">${client.invoiceAddress}<//><//>`}
      ${(students.length > 0 || !bookings.length || data.bookingsOf(id).some(b => b.type === 'LESSON')) && html`<${SectionTitle} action=${html`<${Button} kind="plain" href=${`#/student/new?client=${id}`}>Add student<//>`}>Students<//>
        ${!students.length && html`<${Quiet}>Add one to keep notes on their lessons.<//>`}<${Rows}>${students.map(s => html`<${StudentRow} key=${s.id} student=${s} />`)}<//>`}
    </div></div><//>`;
}
/** Lessons that are ready for an invoice, for a client who has any. Somebody else may be the one to charge. */
export function LessonsToBillRow({ clientId }) {
  const { data, today } = useHarpy();
  return lessonsToBill(data, today).map(({ client: payer, lessons }) => {
    const theirs = payer.id === clientId ? lessons : lessons.filter(b => b.clientId === clientId);
    return theirs.length > 0 && html`<${Row} key=${payer.id} icon="student" title=${`${lessonCount(theirs.length)} to invoice${payer.id === clientId ? '' : ` to ${payer.name}`}`} detail=${asDates(theirs.map(l => l.date))} href=${`#/invoice/new?client=${payer.id}&toBill=1`} />`;
  });
}
/** Money they have paid that isn't for anything yet. */
export function CreditRows({ clientId }) {
  const { data } = useHarpy();
  return creditsFor(data, clientId).map(c => html`<${CreditRow} credit=${c} owed=${isOwedCredit(c)} />`);
}
/** Who the paperwork is made out to, when that isn't the client themselves. */
function BusinessFields({ client, onChange }) {
  return html`<${Field} label="Business name" capitals="words" value=${client.businessName} onChange=${businessName => onChange({ businessName })}
      help=${`Invoices and contracts are made out to this${client.name.trim() && worksFor(client) ? `, for the attention of ${client.name.trim()}` : ''}`} />
    <${Field} label="ABN" value=${client.abn} onChange=${abn => onChange({ abn })} error=${abnProblem(client.abn)} />
    <${Field} label="Email for invoices" type="email" value=${client.invoiceEmail} onChange=${invoiceEmail => onChange({ invoiceEmail })} help="Invoices and receipts go here. Leave it empty to use the email above." />
    <${Field} label="Address for invoices" lines=${2} capitals="words" value=${client.invoiceAddress} onChange=${invoiceAddress => onChange({ invoiceAddress })} help="Leave it empty to use the address above" />`;
}
export function EditClient({ id }) {
  const { data, finish, remove } = useHarpy(), stored = data.client(id), [draft, edit] = useDraft(() => stored ?? NEW_CLIENT, stored), [tried, setTried] = useState(false), [business, setBusiness] = useState(hasBusinessDetails(stored));
  if (id && !stored) return html`<${Missing} />`;
  const save = () => { setTried(true); if (draft.name.trim()) finish(s => s.put('clients', trimmedClient(draft)), id ? null : made => `client/${made}`, `client/${id}`); };
  return html`<${Screen} title=${id ? 'Edit client' : 'New client'} back=${id ? `client/${id}` : 'clients'} save=${{ label: id ? 'Save' : 'Add client', run: save }}>
    <${ClientBasics} client=${draft} onChange=${edit} nameError=${tried && !draft.name.trim() && 'Add a name so you can find them again.'} />
    <${Field} label="What to call them" capitals="words" value=${draft.greetingName} onChange=${greetingName => edit({ greetingName })} help=${draft.name.trim() ? `Messages start with “${greeting(draft)}”` : 'Used in messages. Leave it empty to use their whole name.'} />
    <${Field} label="Address" lines=${2} capitals="words" value=${draft.address} onChange=${address => edit({ address })} help="Printed on their invoices" />
    <${Field} label="Notes" lines=${3} value=${draft.notes} onChange=${notes => edit({ notes })} />
    <${SectionTitle} action=${!business && html`<${Button} kind="plain" onClick=${() => setBusiness(true)}>Add business<//>`}>Business details<//>
    ${business ? html`<${BusinessFields} client=${draft} onChange=${edit} />` : html`<${Quiet}>For a venue, agency, school or company. Its name and ABN go on their invoices.<//>`}
    ${id && (!canDeleteClient(data, id) ? html`<${Quiet}>This client can’t be deleted while they have bookings, invoices, contracts or students.<//>`
      : html`<${DeleteButton} label="Delete client" title=${`Delete ${stored.name}?`} onDelete=${() => remove(`Client, ${stored.name}`, s => s.remove('clients', id), 'clients')}>Their contact details and notes will be removed. ${DELETED_NOTE}<//>`)}<//>`;
}

// Students

export function StudentRow({ student }) {
  const { data, today, minute } = useHarpy(), next = nextOf(data.bookings.filter(b => b.studentId === student.id), today, minute);
  return html`<${Row} title=${student.name} detail=${student.level.trim() || data.client(student.clientId)?.name} trailing=${next && asRelativeDate(next.date, today)} under=${next && asTime(next.startMinute)} href=${`#/student/${student.id}`} />`;
}
export function NoteCard({ note }) {
  const { today } = useHarpy();
  return html`<${Panel} href=${`#/note/${note.id}`}><p class="tempo">${asFullDate(note.date, today)}</p><${Labelled} label="Covered">${note.covered}<//><${Labelled} label="To practise">${note.practice}<//><//>`;
}
/** One student: what they are practising now, their next lesson, and the notes from every lesson. */
export function Student({ id }) {
  const { data, today, minute, go } = useHarpy(), student = data.student(id), [shown, setShown] = useState(20), copy = useCopy();
  if (!student) return html`<${Missing} />`;
  // Only the newest notes count: if nothing was set last time, older practice is finished with.
  const notes = data.notesFor(id), latest = notes[0]?.practice.trim() ? notes[0] : null, lessons = data.bookings.filter(b => b.studentId === id), next = nextOf(lessons, today, minute), client = data.client(student.clientId), taken = lessons.filter(b => isActive(b) && (b.date < today || b.status === 'COMPLETED')).length;
  return html`<${Screen} title=${student.name} back="clients" add=${{ label: 'Add notes', run: () => go(`note/new?student=${id}`) }} actions=${html`<${Button} icon="edit" href=${`#/student/${id}/edit`}>Edit<//>`}>
    ${latest && html`<${Panel}><h3>Practising now</h3><p class="words-only">${latest.practice}</p><div class="buttons-row"><${Button} icon="copy" onClick=${() => copy(`Practice for ${student.name}, from ${asLongDate(latest.date)}:\n\n${latest.practice}`, 'Copied, ready to send')}>Copy to send<//></div><//>`}
    <${Rows}>${next ? html`<${Row} title="Next lesson" detail=${next.venue} trailing=${asRelativeDate(next.date, today)} under=${asTime(next.startMinute)} string="lesson" href=${`#/booking/${next.id}`} />` : html`<${Row} title="Book a lesson" detail="Nothing coming up" href=${`#/booking/new?student=${id}`} />`}
      ${client && html`<${Row} title=${client.name} detail="Client" href=${`#/client/${client.id}`} />`}<${LessonsToBillRow} clientId=${student.clientId} /><//>
    ${(student.level.trim() || student.goals.trim() || taken > 0 || student.lessonCents > 0) && html`<${Panel}><${Labelled} label="Level">${student.level}<//><${Labelled} label="Goals">${student.goals}<//>
      <${Labelled} label="Usual price of a lesson">${student.lessonCents > 0 && asMoney(student.lessonCents)}<//><${Labelled} label="Lessons so far">${taken > 0 && taken}<//><//>`}
    <${SectionTitle}>Lesson notes<//>${!notes.length && html`<${Empty} title="No notes yet">After a lesson, write down what you covered and what to practise. You’ll see it again before the next one.<//>`}
    ${notes.slice(0, shown).map(n => html`<${NoteCard} key=${n.id} note=${n} />`)}${notes.length > shown && html`<${Button} kind="plain" onClick=${() => setShown(shown + 20)}>Show earlier notes<//>`}<//>`;
}
export function EditStudent({ id, client }) {
  const { data, today, finish, remove } = useHarpy(), stored = data.student(id), [draft, edit] = useDraft(() => stored ?? { clientId: client, name: '', level: '', goals: '', lessonCents: 0 }, stored), [tried, setTried] = useState(false), notes = id ? data.notesFor(id).length : 0;
  if (!data.client(draft.clientId)) return html`<${Missing} />`;
  const save = () => { setTried(true); if (draft.name.trim()) finish(s => s.put('students', trimmed(draft, 'name', 'level', 'goals')), id ? null : made => `student/${made}`, `student/${id}`); };
  return html`<${Screen} title=${id ? 'Edit student' : 'New student'} back=${id ? `student/${id}` : `client/${draft.clientId}`} save=${{ label: id ? 'Save' : 'Add student', run: save }}>
    <${Field} label="Name" capitals="words" value=${draft.name} onChange=${name => edit({ name })} error=${tried && !draft.name.trim() && 'Add the student’s name.'} />
    <${Field} label="Level" value=${draft.level} onChange=${level => edit({ level })} help="Such as beginner, or the grade they are working on" />
    <${MoneyField} label="Usual price of a lesson" cents=${draft.lessonCents} onChange=${lessonCents => edit({ lessonCents })} help="Harpy fills it in on their invoices. Leave it empty to go by what you charged last time." />
    ${id && taughtAtOldPrice(data, draft, today) && html`<${Quiet}>${taughtAtOldPrice(data, draft, today)}<//>`}
    <${Field} label="Goals" lines=${3} value=${draft.goals} onChange=${goals => edit({ goals })} help="An exam, a concert, or a piece they want to play" />
    ${id && html`<${DeleteButton} label="Delete student" title=${`Delete ${stored.name}?`} onDelete=${() => remove(`Student, ${stored.name}`, s => deleteStudent(s, data, stored), `client/${stored.clientId}`)}>
      ${notes ? `The notes from their ${notes === 1 ? 'lesson' : `${notes} lessons`} go too. ` : ''}Their bookings stay, without the student’s name. ${DELETED_NOTE}<//>`}<//>`;
}
/** Written during or after a lesson, with last time's practice in view. */
export function EditNote({ id, student: studentId, booking }) {
  const { data, today, finish, remove } = useHarpy(), stored = data.lessonNotes.find(n => n.id === id), [tried, setTried] = useState(false);
  const [draft, edit] = useDraft(() => stored ?? { studentId, bookingId: booking ?? null, date: data.booking(booking)?.date ?? today, covered: '', practice: '' }, stored), student = data.student(draft.studentId);
  if (!student || (id && !stored)) return html`<${Missing} />`;
  const last = data.notesFor(student.id).find(n => n.date < draft.date && n.practice.trim()), empty = !draft.covered.trim() && !draft.practice.trim(), save = () => { setTried(true); if (!empty) finish(s => s.put('lesson_notes', trimmed(draft, 'covered', 'practice')), null, `student/${student.id}`); };
  return html`<${Screen} title=${`Notes for ${student.name}`} back=${`student/${student.id}`} save=${{ run: save }}>
    ${last && html`<${Panel}><${Labelled} label=${`Practice set on ${asShortDate(last.date, today)}`}>${last.practice}<//><//>`}
    <${DateField} label="Lesson date" day=${draft.date} onChange=${date => edit({ date })} />
    <${Field} label="What you covered" lines=${4} value=${draft.covered} onChange=${covered => edit({ covered })} error=${tried && empty && 'Write something here or below first.'} />
    <${Field} label="To practise for next time" lines=${4} value=${draft.practice} onChange=${practice => edit({ practice })} />
    ${id && html`<${DeleteButton} label="Delete these notes" title="Delete these notes?" onDelete=${() => remove(`Lesson notes, ${student.name}`, s => s.remove('lesson_notes', id), `student/${student.id}`)}>The lesson itself stays in your calendar. ${DELETED_NOTE}<//>`}<//>`;
}

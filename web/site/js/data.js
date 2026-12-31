/*
 * Every record at one moment, sorted the way the phone sorts them. Screens and sums read from this.
 * It is the same as data/HarpyData.kt: plain lists, and lookups that don't search them each time.
 */
import { by, distinct, filled, groupBy, sorted } from './formats.js';
import { typeName } from './words.js';

const name = row => row.name.toLowerCase();
const newest = [row => -row.date, row => row.id];
/** list name: [table, order]. Ids made here and by the phone go up with time, so they settle a tie. */
const LISTS = {
  clients: ['clients', by(name)],
  bookings: ['bookings', by(b => b.date, b => b.startMinute, b => b.id)],
  packing: ['packing_items', by(p => p.position, p => p.id)],
  songs: ['songs', by(s => s.title.toLowerCase())],
  setListItems: ['set_list_items', by(i => i.position, i => i.id)],
  packages: ['packages', by(name)],
  invoices: ['invoices', backwards(by(i => i.issueDate, i => i.id))],
  invoiceLines: ['invoice_lines', by(l => l.position, l => l.id)],
  payments: ['payments', by(p => p.date, p => p.id)],
  expenses: ['expenses', backwards(by(e => e.date, e => e.id))],
  trips: ['trips', backwards(by(t => t.date, t => t.id))],
  kmRates: ['km_rates', by(r => r.financialYear)],
  students: ['students', by(name)],
  lessonNotes: ['lesson_notes', backwards(by(n => n.date, n => n.id))],
  sheets: ['sheets', by(s => s.position, s => s.id)],
  contracts: ['contracts', backwards(by(c => c.date, c => c.id))],
  contractWordings: ['contract_wordings', by(w => w.kind)],
  equipment: ['equipment', by(name, e => e.id)],
  harpProfiles: ['harp_profiles', by(p => p.equipmentId)],
  careJobs: ['care_jobs', by(j => j.id)],
  careEntries: ['care_entries', backwards(by(e => e.date, e => e.id))],
  taxYearDetails: ['tax_years', by(y => y.financialYear)],
  otherIncome: ['other_income', backwards(by(i => i.date, i => i.id))],
  homeHours: ['home_hours', backwards(by(h => h.date, h => h.id))],
  bankLines: ['bank_lines', backwards(by(l => l.date, l => l.id))],
  followUps: ['follow_ups', by(f => f.kind, f => f.recordId)],
  invoiceBookings: ['invoice_bookings', by(l => l.invoiceId, l => l.bookingId)],
  timeOff: ['time_off', by(t => t.firstDay, t => t.id)],
  untoldChanges: ['untold_changes', by(c => c.bookingId)],
  // Read them with typeChoices() in words.js, which shows each once.
  ownBookingTypes: ['own_booking_types', by(t => t.position, name, t => t.id)],
  // And these with genreChoices().
  ownGenres: ['own_genres', by(g => g.position, name, g => g.id)],
  gigs: ['gigs', by(g => g.id)],
  gigTasks: ['gig_tasks', by(t => t.position, t => t.id)],
  musicians: ['musicians', by(name)],
  musicianGear: ['musician_gear', by(g => g.position, g => g.id)],
  gigMusicians: ['gig_musicians', by(p => p.gigId, p => p.musicianId)],
  gigGear: ['gig_gear', by(g => g.position, g => g.id)],
  demos: ['demos', by(d => d.title.toLowerCase(), d => d.id)],
  gigCounts: ['gig_counts', by(c => c.day)],
};
function backwards(order) { return (a, b) => order(b, a); }

/** A sorted list for as long as nothing in its table changes. */
const kept = new WeakMap();
function listFrom(rows, order) {
  if (!kept.has(rows)) kept.set(rows, [...rows.values()].sort(order));
  return kept.get(rows);
}

export class Data {
  #known = {};

  constructor(lists) { Object.assign(this, lists); }

  /** Reads tables as the store holds them: table name to a Map of rows. [one] gives the settings and the branding. */
  static from(tables, one) {
    const lists = { settings: one('settings'), branding: one('branding') };
    for (const [list, [table, order]] of Object.entries(LISTS)) lists[list] = listFrom(tables[table], order);
    return new Data(lists);
  }

  /** The same records with some lists swapped, for seeing what a change would do. */
  with(changes) { return new Data({ ...this, ...changes }); }

  #index(key, make) { return (this.#known[key] ??= make()); }
  #byId(list) { return this.#index(list, () => new Map(this[list].map(row => [row.id, row]))); }
  #groups(list, column) { return this.#index(`${list}/${column}`, () => groupBy(this[list], row => row[column])); }

  client(id) { return this.#byId('clients').get(id) ?? null; }
  booking(id) { return this.#byId('bookings').get(id) ?? null; }
  invoice(id) { return this.#byId('invoices').get(id) ?? null; }
  song(id) { return this.#byId('songs').get(id) ?? null; }
  student(id) { return this.#byId('students').get(id) ?? null; }
  contract(id) { return this.#byId('contracts').get(id) ?? null; }
  item(id) { return this.#byId('equipment').get(id) ?? null; }
  linesOf(invoiceId) { return this.#groups('invoiceLines', 'invoiceId').get(invoiceId) ?? []; }
  paymentsOf(invoiceId) { return this.#groups('payments', 'invoiceId').get(invoiceId) ?? []; }
  invoicesFor(bookingId) { return this.#groups('invoices', 'bookingId').get(bookingId) ?? []; }
  /** What this client booked, whoever the invoice goes to. */
  bookingsOf(clientId) { return this.#groups('bookings', 'clientId').get(clientId) ?? []; }
  /** What this client gets the invoice for, whoever booked it. */
  bookingsBilledTo(clientId) { return this.#index('bookings/payer', () => groupBy(this.bookings, payerOf)).get(clientId) ?? []; }
  expensesOn(day) { return this.#groups('expenses', 'date').get(day) ?? []; }
  packingFor(bookingId) { return this.#groups('packing', 'bookingId').get(bookingId) ?? []; }
  setListFor(bookingId) { return this.#groups('setListItems', 'bookingId').get(bookingId) ?? []; }
  studentsOf(clientId) { return this.#groups('students', 'clientId').get(clientId) ?? []; }
  notesFor(studentId) { return this.#groups('lessonNotes', 'studentId').get(studentId) ?? []; }
  sheetsFor(songId) { return this.#groups('sheets', 'songId').get(songId) ?? []; }
  contractsFor(bookingId) { return this.#groups('contracts', 'bookingId').get(bookingId) ?? []; }

  gig(id) { return this.#byId('gigs').get(id) ?? null; }
  gigOf(bookingId) { return this.#groups('gigs', 'bookingId').get(bookingId)?.[0] ?? null; }
  tasksFor(gigId) { return this.#groups('gigTasks', 'gigId').get(gigId) ?? []; }
  musician(id) { return this.#byId('musicians').get(id) ?? null; }
  gearOf(musicianId) { return this.#groups('musicianGear', 'musicianId').get(musicianId) ?? []; }
  playersAt(gigId) { return this.#groups('gigMusicians', 'gigId').get(gigId) ?? []; }
  gearFor(gigId) { return this.#groups('gigGear', 'gigId').get(gigId) ?? []; }
  demosOf(songId) { return this.#groups('demos', 'songId').get(songId) ?? []; }
  countsFor(gigId) { return this.#groups('gigCounts', 'gigId').get(gigId) ?? []; }

  /** Every invoice or quote that charges for this booking, alone or among others. */
  invoicesCovering(bookingId) {
    return this.#index('covering', () => {
      const covered = this.#groups('invoiceBookings', 'invoiceId'), found = new Map();
      for (const invoice of this.invoices) {
        const ids = [...(covered.get(invoice.id) ?? []).map(l => l.bookingId), ...(invoice.bookingId ? [invoice.bookingId] : [])];
        for (const id of distinct(ids)) if (found.has(id)) found.get(id).push(invoice); else found.set(id, [invoice]);
      }
      return found;
    }).get(bookingId) ?? [];
  }
  /** The bookings that an invoice for several of them charges for, in date order. */
  bookingsOn(invoiceId) {
    const links = this.#groups('invoiceBookings', 'invoiceId').get(invoiceId) ?? [];
    return sorted(links.map(l => this.booking(l.bookingId)).filter(Boolean), b => b.date, b => b.startMinute, b => b.id);
  }
  /** What an invoice or quote is for, whether that is one booking or several. */
  bookingsFor(invoice) { return distinct([this.booking(invoice.bookingId), ...this.bookingsOn(invoice.id)].filter(Boolean)); }

  /** The harps still owned, by name. */
  harps() { return this.equipment.filter(e => e.kind === 'HARP' && e.soldDate === null); }
  /** The booking's own title, or a sensible stand-in such as "Wedding, Priya Nair" or "Lesson, Isla". */
  titleOf(booking) { return booking.title.trim() ? booking.title : [typeName(booking), this.whoFor(booking)].filter(x => x !== undefined).join(', '); }
  /** The student's name, or else the client's. */
  whoFor(booking) { return this.student(booking.studentId)?.name.trim() ? this.student(booking.studentId).name : this.client(contactOf(booking))?.name; }
}

/** Who a booking's invoice goes to: whoever booked, unless somebody else was chosen. */
export const payerOf = booking => booking.invoiceClientId ?? booking.clientId;
/** Whoever booked, or else whoever gets the invoice, when nobody has said who booked. The quote and the contract go to them, and it goes by their name. */
export const contactOf = booking => booking.clientId ?? booking.invoiceClientId ?? null;
/** Somebody other than whoever booked gets the invoice. */
export const isPaidByAnother = booking => payerOf(booking) !== booking.clientId;

/** The name the harpist calls them by, or their whole name if that was never filled in. */
export const nameFor = client => (client?.greetingName.trim() || client?.name.trim() || '');
/** "Hi Mia," */
export const greeting = client => `${filled(['Hi', nameFor(client)]).join(' ')},`;
/** For the end of a text message, where nothing else says who it is from. Emails have the harpist's own signature. */
export const signOff = data => `Kind regards,\n${data.settings.businessName}`.trim();

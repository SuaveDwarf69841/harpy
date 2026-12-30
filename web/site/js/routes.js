/* The screen for each address. ":id" is handed to the screen, and so is anything after a "?". */
import { Home } from './screens/home.js';
import { Calendar, TimeOff } from './screens/calendar.js';
import { Booking, EditBooking, Packing } from './screens/booking.js';
import { Client, Clients, EditClient, EditNote, EditStudent, Student } from './screens/people.js';
import { LessonsToBill, Money, Packages } from './screens/money.js';
import { EditInvoice, Invoice, InvoiceEmail, InvoicePaper, Receipt } from './screens/invoice.js';
import { EditEquipment, EditExpense, EquipmentList, Expenses } from './screens/spending.js';
import { EditTrip, Trips } from './screens/trips.js';
import { EditOtherIncome, HomeHours, OtherIncome } from './screens/hours.js';
import { EditGig, Gig, Gigs } from './screens/gigs.js';
import { EditMusician, GigMusicians, Musician, Musicians, Sound } from './screens/musicians.js';
import { Demos } from './screens/demos.js';
import { Tickets } from './screens/tickets.js';
import { EditSong, Music, SetList, Song } from './screens/music.js';
import { EditCare, EditCareJob, HarpCare, HarpSetup, Harps } from './screens/harps.js';
import { Contract, ContractPaper, Contracts, EditContract, SignContract, Wording } from './screens/contracts.js';
import { Tax, YearChecklist } from './screens/tax.js';
import { Branding, FollowUps, Search, Settings } from './screens/settings.js';
import { Devices } from './screens/devices.js';
import { Maps } from './screens/maps.js';

export const ROUTES = {
  home: Home,
  calendar: Calendar, 'time-off': TimeOff,
  'booking/new': EditBooking, 'booking/:id': Booking, 'booking/:id/edit': EditBooking, 'packing/:id': Packing,
  clients: Clients, 'client/new': EditClient, 'client/:id': Client, 'client/:id/edit': EditClient,
  'student/new': EditStudent, 'student/:id': Student, 'student/:id/edit': EditStudent, 'note/new': EditNote, 'note/:id': EditNote,
  money: Money, 'lessons-to-bill': LessonsToBill, packages: Packages,
  'invoice/new': EditInvoice, 'invoice/:id': Invoice, 'invoice/:id/edit': EditInvoice, 'invoice/:id/paper': InvoicePaper, 'invoice-email': InvoiceEmail, 'receipt/:id': Receipt,
  expenses: Expenses, 'expense/new': EditExpense, 'expense/:id/edit': EditExpense, equipment: EquipmentList, 'equipment/new': EditEquipment, 'equipment/:id/edit': EditEquipment,
  trips: Trips, 'trip/new': EditTrip, 'trip/:id': EditTrip,
  'home-hours': HomeHours, 'other-income': OtherIncome, 'other-income/new': EditOtherIncome, 'other-income/:id/edit': EditOtherIncome,
  music: Music, 'song/new': EditSong, 'song/:id': Song, 'song/:id/edit': EditSong, 'set-list/:id': SetList,
  gigs: Gigs, 'gig/new': EditGig, 'gig/:id': Gig, 'gig/:id/edit': EditGig, 'gig/:id/musicians': GigMusicians, 'gig/:id/sound': Sound, 'gig/:id/tickets': Tickets, demos: Demos, 'gig/:id/demos': Demos,
  musicians: Musicians, 'musician/new': EditMusician, 'musician/:id': Musician, 'musician/:id/edit': EditMusician,
  harps: Harps, 'harp/:id': HarpCare, 'harp/:id/setup': HarpSetup, 'care/new': EditCare, 'care/:id': EditCare, 'care-job/new': EditCareJob, 'care-job/:id': EditCareJob,
  contracts: Contracts, 'contract/new': EditContract, 'contract/:id': Contract, 'contract/:id/edit': EditContract, 'contract/:id/paper': ContractPaper, 'contract/:id/sign': SignContract, 'wording/:kind': Wording,
  tax: Tax, 'year-checklist/:year': YearChecklist,
  'follow-ups': FollowUps, search: Search, settings: Settings, branding: Branding, maps: Maps, devices: Devices,
};

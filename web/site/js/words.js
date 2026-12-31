/*
 * What each choice is called. The keys are what the phone stores, in the order it lists them, and the
 * names are its own, from data/Entities.kt. Every menu that offers "Other" lets the harpist say what
 * it is, so take the name of a record from the functions below and never from the list.
 */
import { distinctBy, sorted, upper } from './formats.js';

export const BOOKING_TYPES = { WEDDING: 'Wedding', EVENT: 'Event', FUNERAL: 'Funeral', LESSON: 'Lesson', OTHER: 'Other' };
export const BOOKING_STATUSES = { ENQUIRY: 'Enquiry', CONFIRMED: 'Confirmed', COMPLETED: 'Completed', CANCELLED: 'Cancelled' };
export const KINDS = { QUOTE: 'Quote', INVOICE: 'Invoice' };
export const NUMBER_PREFIX = { QUOTE: 'Q-', INVOICE: 'INV-' };
export const INCOME_TYPES = { EVENTS: 'Events', LESSONS: 'Lessons' };
export const OTHER_INCOME_KINDS = { TIPS: 'Tips', ROYALTIES: 'Royalties', RECORDINGS: 'Recordings and downloads', GRANTS: 'Grants and prizes', HIRE: 'Hiring out a harp', OTHER: 'Other income' };
/** EQUIPMENT is never stored with an expense: the form saves these as equipment instead. */
export const CATEGORIES = {
  STRINGS: 'Strings', REPAIRS: 'Repairs and regulation', INSURANCE: 'Insurance', SHEET_MUSIC: 'Sheet music', CLOTHING: 'Performance clothing',
  PARKING: 'Parking and tolls', TRAVEL: 'Flights and accommodation', ADVERTISING: 'Advertising', PHONE: 'Phone and internet', TRAINING: 'Training',
  MUSICIANS: 'Other musicians and agents', ADMIN: 'Fees and software', EQUIPMENT: 'Harps and equipment', OTHER: 'Other',
};
export const HOME_WORK = { TEACHING: 'Teaching', PRACTICE: 'Practice', ADMIN: 'Paperwork and email', OTHER: 'Other work' };
export const EQUIPMENT_KINDS = { HARP: 'Harp', SOUND: 'Amp or microphone', COMPUTER: 'Computer or tablet', ACCESSORY: 'Stool, stand or trolley', OTHER: 'Other' };
export const HARP_TYPES = { PEDAL: 'Pedal harp', LEVER: 'Lever harp', OTHER: 'Other harp' };
export const CARE_KINDS = { STRINGS: 'Strings', REGULATION: 'Regulation', REPAIR: 'Repair', OTHER: 'Other' };
export const CONTRACT_KINDS = { PERFORMANCE: 'Performance agreement', LESSONS: 'Lesson agreement' };
export const CONTRACT_STATUSES = { DRAFT: 'Not signed', SIGNED: 'Signed', CANCELLED: 'Cancelled' };
export const GIG_KINDS = { FOLK_IN_THE_YARD: 'Folk in the Yard', OTHER: 'Other' };
/** The websites whose numbers for a gig are kept. */
export const COUNT_SOURCES = { HUMANITIX: 'Humanitix', FACEBOOK: 'Facebook', INSTAGRAM: 'Instagram' };
export const DEPRECIATION = { SMALL_BUSINESS: 'Small business rules', DIMINISHING: 'Effective life, diminishing value', PRIME_COST: 'Effective life, prime cost' };
export const PAPER_STYLES = { CLASSIC: 'Classic', BAND: 'Colour band', CENTRED: 'Centred', STRINGS: 'Harp strings' };

/** Where a choice comes in its list, for putting things in the usual order. */
export const placeIn = (choices, key) => Object.keys(choices).indexOf(key);

/** The words to keep with a record, which are none once something other than "Other" is chosen. */
export const ownWords = (isOther, typed) => (isOther ? typed.trim() : '');
/** Ready to stand alone. The harpist may have typed "recording session", but "eBay sales" keeps its own capitals. */
const asName = words => (/\p{Lu}/u.test(words.split(' ')[0]) ? words : upper(words));
const named = (choices, key, typed) => asName(ownWords(key === 'OTHER', typed)) || choices[key];

export const typeName = booking => named(BOOKING_TYPES, booking.type, booking.otherType);
/** "wedding", for the middle of a sentence. The harpist's own words stay as they typed them. */
export const typeInSentence = booking => ownWords(booking.type === 'OTHER', booking.otherType) || BOOKING_TYPES[booking.type].toLowerCase();
export const incomeName = income => named(OTHER_INCOME_KINDS, income.kind, income.otherKind);
export const categoryName = expense => named(CATEGORIES, expense.category, expense.otherCategory);
export const workName = hours => named(HOME_WORK, hours.work, hours.otherWork);
export const equipmentKindName = item => named(EQUIPMENT_KINDS, item.kind, item.otherKind);
export const harpTypeName = profile => named(HARP_TYPES, profile.type, profile.otherType);
/** "Pedal harp" or "Lever harp", or null when nobody has said which. */
export const harpName = booking => HARP_TYPES[booking.harp] ?? null;
export const gigKindName = gig => named(GIG_KINDS, gig.kind, gig.otherKind);

/*
 * What a booking can be, for the chips at the top of its form: the types that Harpy has, then the
 * ones that the harpist added, then "Other" for something that only comes up once.
 */

/** [words] are the name of one that the harpist added. A booking of it is an "Other" with those words. */
const typeChoice = (type, words = '') => ({ type, words, name: named(BOOKING_TYPES, type, words) });
/** Shows each name once, because the same one may have been added on the phone and on the website. */
export function typeChoices(types) {
  const harpys = Object.keys(BOOKING_TYPES).map(type => typeChoice(type));
  const own = types.map(t => typeChoice('OTHER', t.name.trim())).filter(c => c.words && !called(harpys, c.words));
  return [...harpys.slice(0, -1), ...distinctBy(own, c => c.words.toLowerCase()), harpys.at(-1)];
}
export const called = (choices, name) => choices.find(c => c.name.toLowerCase() === name.trim().toLowerCase());
/** Which of these [booking] is. Words that aren't in the list are under "Other". */
export function choiceOf(choices, booking) {
  const own = booking.type === 'OTHER' && called(choices, booking.otherType);
  return own?.words ? own : choices.find(c => c.type === booking.type && !c.words);
}

/*
 * The genres of music that a client can ask for, for the chips under those: the ones that Harpy has,
 * and then the ones that the harpist added. A booking keeps the names of any that were chosen.
 */

/** Songs have these as tags too. */
export const GENRES = ['Classical', 'Celtic', 'Folk', 'Pop', 'Film', 'Jazz', 'Sacred'];
/** On one line, because a booking keeps one to a line, and with a capital like the rest of the list. */
export const genreName = typed => asName(typed.trim().replace(/\s+/g, ' '));
/** Shows each name once, for the same reason as typeChoices. */
export const genreChoices = own => distinctBy([...GENRES, ...own.map(g => genreName(g.name)).filter(Boolean)], g => g.toLowerCase());
/** What the client asked for. */
export const genreList = booking => booking.genres.split('\n').filter(g => g.trim());
/** "Classical, Pop" */
export const genreNames = booking => genreList(booking).join(', ');

/** Ways to pay that Harpy offers. Anything else is the harpist's own words, kept in the same column. */
export const PAYMENT_METHODS = ['Bank transfer', 'Cash', 'Card'];
export const OTHER_METHOD = 'Other';
/** What to store when "Other" is chosen. Typing one that Harpy offers is the same as choosing it. */
export function otherMethod(typed) {
  const own = asName(typed.trim());
  return PAYMENT_METHODS.find(m => m.toLowerCase() === own.toLowerCase()) ?? (own || OTHER_METHOD);
}
export const methodInSentence = method => (PAYMENT_METHODS.includes(method) || method === OTHER_METHOD ? method.toLowerCase() : method);

/** Words typed before for "Other", the latest first, to be offered again so that the same thing keeps one name. */
export const pastWords = (list, words) => distinctBy(sorted(list, x => x.id).reverse().map(words).map(w => w.trim()).filter(Boolean), w => w.toLowerCase());
/** Without the ones that have a chip of their own. */
export function pastBookingTypes(data) {
  const choices = typeChoices(data.ownBookingTypes);
  return pastWords(data.bookings, b => ownWords(b.type === 'OTHER', b.otherType)).filter(w => !called(choices, w));
}
export const pastIncomeKinds = data => pastWords(data.otherIncome, i => ownWords(i.kind === 'OTHER', i.otherKind));
export const pastCategories = data => pastWords(data.expenses, e => ownWords(e.category === 'OTHER', e.otherCategory));
export const pastHomeWork = data => pastWords(data.homeHours, h => ownWords(h.work === 'OTHER', h.otherWork));
export const pastEquipmentKinds = data => pastWords(data.equipment, e => ownWords(e.kind === 'OTHER', e.otherKind));
export const pastHarpTypes = data => pastWords(data.harpProfiles, p => ownWords(p.type === 'OTHER', p.otherType));
export const pastGigKinds = data => pastWords(data.gigs, g => ownWords(g.kind === 'OTHER', g.otherKind));
export const pastCalls = data => pastWords(data.invoices, i => ownWords(i.otherCalls > 0, i.otherCallsName));
export const pastPaymentMethods = data => pastWords(data.payments.filter(p => p.creditInvoiceId === null && !PAYMENT_METHODS.includes(p.method) && p.method !== OTHER_METHOD), p => p.method);

/** Lower case without accents or apostrophes, so "faure" finds "Fauré" and "carolans" finds "Carolan's". */
export const searchable = text => text.normalize('NFD').replace(/[\p{M}'’‘`]/gu, '').toLowerCase().trim();

export function isValidAbn(text) {
  const digits = text.replace(/\s/g, '');
  if (!/^\d{11}$/.test(digits)) return false;
  const weights = [10, 1, 3, 5, 7, 9, 11, 13, 15, 17, 19];
  return [...digits].reduce((total, c, i) => total + (Number(c) - (i === 0 ? 1 : 0)) * weights[i], 0) % 89 === 0;
}
/** What to say under a field for an ABN, which can be left empty. */
export const abnProblem = text => (text.trim() && !isValidAbn(text) ? 'Check this ABN. It should have 11 digits.' : '');
/** An ABN is written as 51 824 753 556, however it was typed. */
export function spacedAbn(abn) {
  const digits = abn.replace(/\s/g, '');
  return digits.length === 11 ? `${digits.slice(0, 2)} ${digits.slice(2).match(/.{3}/g).join(' ')}` : abn;
}

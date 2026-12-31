/* How a booking is named to the client. The same as the top of feature/invoices/InvoicePaper.kt on the phone. */
import { isPaidByAnother } from '../data.js';
import { MONTHS, asLongDate, asSentence, dateOf, distinct, filled } from '../formats.js';
import { typeInSentence, typeName } from '../words.js';

/** The name of a public sort of event, such as "Christmas in the atrium". Other bookings go by their type. */
export const ownName = booking => (booking.type === 'EVENT' || booking.type === 'OTHER' ? booking.title.trim() : '');
/** An "Other" that the harpist never described is a performance, because the client reads this. */
const undescribed = booking => booking.type === 'OTHER' && !booking.otherType.trim();
export const kindOfEvent = booking => ownName(booking) || (undescribed(booking) ? 'Performance' : typeName(booking));
/** Nobody is having their own funeral, so a message to the family says "the". */
const yourOrThe = booking => (booking.type === 'FUNERAL' ? 'the' : 'your');
/** "your wedding", "the funeral" or the name of a public event, for the middle of a sentence. See [whose]. */
export const yourEvent = (booking, word = yourOrThe(booking)) => ownName(booking) || `${word} ${undescribed(booking) ? 'performance' : typeInSentence(booking)}`;
const whenAndWhere = booking => ` on ${asLongDate(booking.date)}${booking.venue.trim() ? ` at ${booking.venue.trim()}` : ''}`;
/** "Wedding on 3 January 2027 at Sandalford Estate" */
export const occasion = booking => kindOfEvent(booking) + whenAndWhere(booking);
/** " for your wedding on 3 January 2027 at Sandalford Estate", or nothing without a booking. [readerId] is the client it goes to. */
export const forBooking = (data, booking, readerId) => (booking ? ` for ${yourEvent(booking, whose(data, booking, readerId))}${whenAndWhere(booking)}` : '');

/** Who booked it, when that isn't [payerId], such as the couple whose planner pays or the family whose plan manager does. */
export function bookerOf(data, booking, payerId) {
  const booker = data.client(booking.clientId);
  return booker && booker.id !== payerId && booker.name.trim() ? booker : null;
}
/** [occasion] for the top of a paper, with who booked it when the paper is for somebody else. */
export function occasionFor(data, booking, payerId) {
  const booker = booking && bookerOf(data, booking, payerId);
  return booking ? `${occasion(booking)}${booker ? `, booked by ${booker.name.trim()}` : ''}` : '';
}
const SAME_WEDDING_DAYS = 30;
/** An agency, a planner or a venue books weddings that aren't its own. Somebody else getting the invoice gives it away, and so do two of them well apart. */
export const isForOthers = (data, booking) => booking.type === 'WEDDING' && booking.clientId !== null && (isPaidByAnother(booking) ||
  data.bookingsOf(booking.clientId).some(b => b.type === 'WEDDING' && b.status !== 'CANCELLED' && Math.abs(b.date - booking.date) > SAME_WEDDING_DAYS));
/** "your" to go before the event, or "the" for a reader who didn't book it, or who books for other people. */
export const whose = (data, booking, readerId) => ((booking.clientId !== null && booking.clientId !== readerId) || isPaidByAnother(booking) || isForOthers(data, booking) ? 'the' : yourOrThe(booking));
/** " for 4 harp lessons", " for your wedding on 3 January 2027 at Sandalford Estate", or nothing without a booking. */
export function forWhat(data, invoice) {
  const covered = data.bookingsOn(invoice.id);
  if (covered.length < 2) return forBooking(data, covered[0] ?? data.booking(invoice.bookingId), invoice.clientId);
  return ` for ${covered.length} ${covered.every(b => b.type === 'LESSON') ? 'harp lessons' : 'bookings'}`;
}

/** "26 November, 3 and 10 December 2026". The year comes once, after its last month. */
export function asDates(days) {
  const months = [];
  for (const { year, month, day } of distinct(days).sort((a, b) => a - b).map(dateOf)) {
    const last = months.at(-1);
    if (last?.year === year && last.month === month) last.days.push(day); else months.push({ year, month, days: [day] });
  }
  return months.map(({ year, month, days }, i) => `${asSentence(days)} ${MONTHS[month - 1]}${months[i + 1]?.year === year ? '' : ` ${year}`}`).join(', ');
}

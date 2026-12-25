/* How a booking is named to the client. The same as the top of feature/invoices/InvoicePaper.kt on the phone. */
import { MONTHS, asLongDate, asSentence, dateOf, distinct, filled } from '../formats.js';
import { typeInSentence, typeName } from '../words.js';

/** The name of a public sort of event, such as "Christmas in the atrium". Other bookings go by their type. */
export const ownName = booking => (booking.type === 'EVENT' || booking.type === 'OTHER' ? booking.title.trim() : '');
/** An "Other" that the harpist never described is a performance, because the client reads this. */
const undescribed = booking => booking.type === 'OTHER' && !booking.otherType.trim();
export const kindOfEvent = booking => ownName(booking) || (undescribed(booking) ? 'Performance' : typeName(booking));
/** "your wedding", or the name of a public event, for the middle of a sentence. */
export const yourEvent = booking => ownName(booking) || `your ${undescribed(booking) ? 'performance' : typeInSentence(booking)}`;
const whenAndWhere = booking => ` on ${asLongDate(booking.date)}${booking.venue.trim() ? ` at ${booking.venue.trim()}` : ''}`;
/** "Wedding on 3 January 2027 at Sandalford Estate" */
export const occasion = booking => kindOfEvent(booking) + whenAndWhere(booking);
/** " for your wedding on 3 January 2027 at Sandalford Estate", or nothing without a booking. */
export const forBooking = booking => (booking ? ` for ${yourEvent(booking)}${whenAndWhere(booking)}` : '');
/** " for 4 harp lessons", " for your wedding on 3 January 2027 at Sandalford Estate", or nothing without a booking. */
export function forWhat(data, invoice) {
  const covered = data.bookingsOn(invoice.id);
  if (!covered.length) return forBooking(data.booking(invoice.bookingId));
  if (covered.length === 1) return forBooking(covered[0]);
  return ` for ${covered.length} ${covered.every(b => b.type === 'LESSON') ? 'harp lessons' : 'bookings'}`;
}
export const addressLines = client => filled([client?.name, client?.address, client?.email]);

/** "26 November, 3 and 10 December 2026". The year comes once, after its last month. */
export function asDates(days) {
  const months = [];
  for (const { year, month, day } of distinct(days).sort((a, b) => a - b).map(dateOf)) {
    const last = months.at(-1);
    if (last?.year === year && last.month === month) last.days.push(day); else months.push({ year, month, days: [day] });
  }
  return months.map(({ year, month, days }, i) => `${asSentence(days)} ${MONTHS[month - 1]}${months[i + 1]?.year === year ? '' : ` ${year}`}`).join(', ');
}

package app.harpy.feature.bookings

import androidx.compose.runtime.Composable
import app.harpy.ui.ComingSoon
import app.harpy.ui.HarpyScope

/** Month calendar and the bookings on the chosen day. */
@Composable
fun HarpyScope.CalendarScreen() = ComingSoon("Calendar")

/** One booking: times, venue, client, notes, and links to its set list, packing list and invoices. */
@Composable
fun HarpyScope.BookingScreen(id: Long) = ComingSoon("Booking", ::back)

/** [id] 0 is a new booking, optionally with the day or client already chosen. */
@Composable
fun HarpyScope.EditBookingScreen(id: Long, date: Long?, clientId: Long?) = ComingSoon("Edit booking", ::back)

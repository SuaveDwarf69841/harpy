package app.harpy.feature.expenses

import androidx.compose.runtime.Composable
import app.harpy.ui.ComingSoon
import app.harpy.ui.HarpyScope

@Composable
fun HarpyScope.ExpensesScreen() = ComingSoon("Expenses", ::back)

/** Includes the receipt photo and business-use percentage. */
@Composable
fun HarpyScope.EditExpenseScreen(id: Long) = ComingSoon("Edit expense", ::back)

/** Trip log, with trips suggested from past bookings. */
@Composable
fun HarpyScope.TripsScreen() = ComingSoon("Trips", ::back)

/** [bookingId] fills in a new trip from that booking. */
@Composable
fun HarpyScope.EditTripScreen(id: Long, bookingId: Long?) = ComingSoon("Edit trip", ::back)

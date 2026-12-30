package app.harpy.feature.expenses

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.room.withTransaction
import app.harpy.data.Booking
import app.harpy.data.Trip
import app.harpy.domain.CAR_CAP_TENTHS
import app.harpy.domain.CarDistance
import app.harpy.domain.FinancialYear
import app.harpy.domain.asKm
import app.harpy.domain.asShortDate
import app.harpy.domain.byCar
import app.harpy.feature.undo.DELETED_NOTE
import app.harpy.platform.routeBetween
import app.harpy.ui.ChoiceChips
import app.harpy.ui.ChoiceField
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.DateField
import app.harpy.ui.EmptyState
import app.harpy.ui.FactRow
import app.harpy.ui.Field
import app.harpy.ui.HarpyScope
import app.harpy.ui.KmField
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.catchUp
import app.harpy.ui.listPadding
import app.harpy.ui.rememberDiscardGuard
import app.harpy.ui.rememberDraft
import app.harpy.ui.strings

private const val SUGGESTIONS_SHOWN = 3

/** Trip log, with trips suggested from past bookings. */
@Composable
fun HarpyScope.TripsScreen(first: FinancialYear? = null) {
    var endYear by rememberSaveable { mutableIntStateOf((first ?: FinancialYear.of(today)).endYear) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf(false) }

    val year = FinancialYear(endYear)
    val trips = data.trips.filter { it.date in year }
    val everyMissing = data.bookingsWithoutTrip(today)
    val missing = everyMissing.filter { it.date in year }
    val ready = missing.map(data::tripFrom).filter { it.kmTenths > 0 }

    Screen("Trip log", ::back, floatingAction = { AddButton("Add trip") { go(Routes.editTrip()) } }) { padding ->
        LazyColumn(contentPadding = listPadding(padding), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { YearField(year, yearsWith(data.trips.map { it.date } + everyMissing.map { it.date }, today)) { endYear = it.endYear; showAll = false } }
            if (trips.isNotEmpty()) item { CarTotals(trips.byCar()) }

            if (missing.isNotEmpty()) {
                item {
                    SectionTitle("Bookings without a trip") {
                        if (ready.size > 1) TextButton(onClick = { asking = true }) { Text("Add ${ready.size} trips") }
                    }
                }
                items(if (showAll) missing else missing.take(SUGGESTIONS_SHOWN), key = { "booking ${it.id}" }) { MissingTripRow(it) }
                if (!showAll && missing.size > SUGGESTIONS_SHOWN) {
                    item { TextButton(onClick = { showAll = true }) { Text("Show all ${missing.size}") } }
                }
            }

            if (trips.isEmpty()) {
                item {
                    EmptyState(
                        "No trips in ${year.label}",
                        if (missing.isEmpty()) "Add each drive for the business. Bookings you have driven to will be suggested here." else "Tap a booking above to add its trip, or add another drive for the business.",
                    )
                }
            }
            trips.groupBy { it.date.monthLabel() }.forEach { (month, inMonth) ->
                item(key = month) {
                    SectionTitle(month) { Text(inMonth.sumOf { it.kmTenths }.asKm(), style = MaterialTheme.typography.titleSmall) }
                }
                items(inMonth, key = { it.id }) { TripRow(it) }
            }
        }
    }

    if (asking) {
        ConfirmDialog(
            "Add ${ready.size} trips?", "Each one is logged as a return trip. It takes the date and place from its booking, and the distance from the booking or your last trip there. Only add them if you drove your own car to all of them.",
            confirm = "Add trips", onDismiss = { asking = false },
            onConfirm = {
                asking = false
                write<Unit> { expenses().saveTrips(ready) }
            },
        )
    }
}

/** How close each car is to the 5,000 km a year that can be claimed. */
@Composable
private fun CarTotals(cars: List<CarDistance>) = Panel {
    cars.forEach { car ->
        Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FactRow(car.car.ifBlank { "Car not named" }, car.tenths.asKm(), strong = true)
            LinearProgressIndicator(
                progress = { car.claimableTenths.toFloat() / CAR_CAP_TENTHS }, Modifier.fillMaxWidth(),
                color = if (car.overTenths > 0) MaterialTheme.strings.warning else MaterialTheme.colorScheme.primary,
                drawStopIndicator = {},
            )
            SmallNote(
                if (car.overTenths > 0) "${car.overTenths.asKm()} over the 5,000 km a year you can claim by the kilometre. Ask your accountant about a logbook instead."
                else "${(CAR_CAP_TENTHS - car.tenths).asKm()} left of the 5,000 km a year you can claim by the kilometre.",
            )
        }
    }
    SmallNote("This limit is for cars. A van or ute that carries a tonne or more is claimed on its actual costs.")
}

@Composable
private fun HarpyScope.MissingTripRow(booking: Booking) {
    val trip = data.tripFrom(booking)
    ListRow(
        trip.purpose,
        detail = listOf(booking.date.asShortDate(today), booking.venue).filter { it.isNotBlank() }.joinToString(", "),
        trailing = "Add trip",
        trailingDetail = if (trip.kmTenths > 0) trip.kmTenths.asKm() else "",
        string = MaterialTheme.strings.of(booking.type),
        onClick = { go(Routes.editTrip(bookingId = booking.id)) },
    )
}

@Composable
private fun HarpyScope.TripRow(trip: Trip) = ListRow(
    trip.purpose,
    detail = listOf(trip.date.asShortDate(today), trip.route).filter { it.isNotBlank() }.joinToString(", "),
    trailing = trip.kmTenths.asKm(), trailingDetail = trip.wayLabel,
    onClick = { go(Routes.editTrip(trip.id)) },
)

/** Takes an address or the name of a place, and offers ones used before. */
@Composable
private fun PlaceField(label: String, value: String, known: List<String>, onChange: (String) -> Unit) = Column {
    Field(label, value, onChange, lines = 2, capitals = KeyboardCapitalization.Words)
    Suggestions(known, { it }, onChange)
}

/** [bookingId] fills in a new trip from that booking. */
@Composable
fun HarpyScope.EditTripScreen(id: Long, bookingId: Long?) {
    val stored = data.trips.firstOrNull { it.id == id }
    if (id != 0L && stored == null) return
    val context = LocalContext.current

    val original by rememberDraft {
        stored ?: data.booking(bookingId)?.let(data::tripFrom) ?: Trip(date = today, fromPlace = data.usualStart(), car = data.knownCars().firstOrNull().orEmpty(), returnTrip = true)
    }
    var draft by rememberDraft { original }
    // As it was filled in, before anything is typed over it. Trying one way and then return gives back the same total.
    var untyped by rememberDraft { original }
    var typed by rememberSaveable { mutableStateOf(false) }
    var checked by rememberSaveable { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf(false) }
    var filledIn by rememberSaveable { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }

    val purposeError = if (checked && draft.purpose.isBlank()) "Say what the trip was for" else ""
    val kmError = if (checked && draft.kmTenths == 0L) "Enter how far you drove" else ""
    val linked = data.booking(draft.bookingId)
    val choices = (listOfNotNull(linked) + data.bookingsToDriveTo(today)).distinctBy { it.id }
    val sameBooking = data.trips.firstOrNull { it.bookingId != null && it.bookingId == draft.bookingId && it.id != draft.id }

    fun fillIn(trip: Trip) {
        draft = trip
        untyped = trip
        typed = false
        filledIn++
    }

    fun save() {
        checked = true
        if (saving || draft.purpose.isBlank() || draft.kmTenths == 0L) return
        saving = true
        val edited = catchUp(original, draft, stored).trimmed()
        write(then = { _: Unit -> back() }, refused = { saving = false }) { expenses().save(edited) }
    }

    Screen(
        if (id == 0L) "New trip" else "Edit trip", rememberDiscardGuard(draft != original, ::back),
        actions = { if (id != 0L) IconButton(onClick = { asking = true }) { Icon(Icons.Outlined.Delete, "Delete trip") } },
        bottomBar = { SaveBar("Save trip") { save() } },
    ) { padding ->
        ScrollBody(padding) {
            if (choices.isNotEmpty()) {
                ChoiceField(
                    "Booking", linked, listOf<Booking?>(null) + choices,
                    { if (it == null) "Not for a booking" else "${it.date.asShortDate(today)}, ${data.titleOf(it)}" },
                    { booking ->
                        // A new trip takes everything from the booking. One already saved only gains the link.
                        if (booking == null || id != 0L) draft = draft.copy(bookingId = booking?.id) else fillIn(data.tripFrom(booking).copy(car = draft.car))
                    },
                )
            }
            if (sameBooking != null) {
                ListRow(
                    "This booking already has a trip", detail = "${sameBooking.date.asShortDate(today)}, ${sameBooking.kmTenths.asKm()}. Tap to open it.",
                    string = MaterialTheme.strings.warning, onClick = { replaceWith(Routes.editTrip(sameBooking.id)) },
                )
            }
            if (id == 0L && linked != null && !linked.tripSkipped && sameBooking == null) {
                TextButton(onClick = { write(then = { _: Unit -> back() }) { withTransaction { (listOf(linked) + data.sameDrive(linked)).forEach { expenses().skipTrip(it.id) } } } }) { Text("I didn't drive to this one") }
            }
            Field("Purpose", draft.purpose, { draft = draft.copy(purpose = it) }, error = purposeError, help = "Such as the performance, rehearsal or repair it was for")
            if (id == 0L && draft.bookingId == null && draft.kmTenths == 0L) {
                Suggestions(data.pastTrips(draft.purpose), { listOf(it.purpose, it.toPlace).filter(String::isNotBlank).joinToString(", ") }) { past ->
                    fillIn(past.copy(id = 0, date = draft.date, returnTrip = past.returnTrip ?: true))
                }
            }
            DateField("Date", draft.date, { draft = draft.copy(date = it) })
            if (draft.date > today) SmallNote("This date hasn't happened yet.")
            PlaceField("Start address or place", draft.fromPlace, data.startsLike(if (draft.fromPlace == untyped.fromPlace) "" else draft.fromPlace, not = draft.fromPlace)) { draft = draft.copy(fromPlace = it) }
            PlaceField("End address or place", draft.toPlace, data.endsLike(draft.toPlace, linked, not = draft.fromPlace)) { draft = draft.copy(toPlace = it) }
            if (draft.toPlace.isNotBlank()) {
                TextButton(onClick = { draft.trimmed().let { context.routeBetween(it.fromPlace, it.toPlace) } }) { Text("See how far it is in Maps") }
            }
            ChoiceChips(draft.returnTrip, listOf(false, true), { if (it == true) "Return trip" else "One way" }, { back ->
                draft = if (typed) draft.withReturn(back == true) else draft.copy(returnTrip = back, kmTenths = untyped.withReturn(back == true).kmTenths)
                filledIn++
            })
            key(filledIn) {
                KmField(
                    if (draft.returnTrip == true) "Distance each way" else "Distance driven", draft.legTenths,
                    { if (it != draft.legTenths) { typed = true; draft = draft.withLeg(it) } }, error = kmError,
                    help = if (draft.returnTrip == null) "The whole trip, there and back" else "",
                )
            }
            if (draft.returnTrip == true && draft.kmTenths > 0) FactRow("Total, there and back", draft.kmTenths.asKm(), strong = true)
            val earlier = linked?.takeIf { id == 0L && it.returnKmTenths == 0L }?.let(data::earlierTripTo)
            if (earlier != null && earlier.kmTenths == draft.kmTenths) SmallNote("The same as your trip there on ${earlier.date.asShortDate(today)}.")
            Field("Car", draft.car, { draft = draft.copy(car = it) }, capitals = KeyboardCapitalization.Words, help = "Each car has its own 5,000 km limit")
            Suggestions(data.knownCars().filterNot { it.equals(draft.car.trim(), ignoreCase = true) }.take(3), { it }) { draft = draft.copy(car = it) }
        }
    }

    if (asking) {
        ConfirmDialog(
            "Delete this trip?", "The ATO asks you to keep records for 5 years, so only delete a mistake. $DELETED_NOTE",
            confirm = "Delete", onDismiss = { asking = false },
            onConfirm = { asking = false; delete("Trip, ${original.purpose}", then = ::back) { expenses().delete(original) } },
        )
    }
}

package app.harpy.feature.bookings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SuggestionChip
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.Client
import app.harpy.data.typeName
import app.harpy.domain.asShortDate
import app.harpy.domain.clashesWith
import app.harpy.domain.isActive
import app.harpy.domain.timeBlock
import app.harpy.feature.clients.ClientBasics
import app.harpy.feature.clients.ClientPicker
import app.harpy.feature.clients.PayerBasics
import app.harpy.feature.clients.nameAndBusiness
import app.harpy.feature.gigs.GIGS_TITLE
import app.harpy.feature.invoices.asDates
import app.harpy.feature.maps.PlaceFields
import app.harpy.feature.maps.SaveWhenFound
import app.harpy.feature.maps.TravelNote
import app.harpy.feature.maps.WAITING_LABEL
import app.harpy.feature.maps.rememberPlaceLookup
import app.harpy.feature.phonecalendar.clashingWith
import app.harpy.feature.phonecalendar.phoneEvents
import app.harpy.feature.undo.DELETED_NOTE
import app.harpy.ui.ChoiceChips
import app.harpy.ui.ChoiceField
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.DateField
import app.harpy.ui.Field
import app.harpy.ui.FieldPair
import app.harpy.ui.HarpyScope
import app.harpy.ui.IntField
import app.harpy.ui.KmField
import app.harpy.ui.ListRow
import app.harpy.ui.MoneyField
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.SwitchRow
import app.harpy.ui.TimeField
import app.harpy.ui.catchUp
import app.harpy.ui.rememberDiscardGuard
import app.harpy.ui.rememberDraft
import app.harpy.ui.stop
import app.harpy.ui.strings

/** [id] 0 is a new booking, optionally with the day, [start], client or student already chosen, or [again] for more like an earlier one. With both the same, it was called off and gets a new day. */
@Composable
fun HarpyScope.EditBookingScreen(id: Long, date: Long?, clientId: Long?, studentId: Long? = null, again: Long? = null, start: Int? = null) {
    if (id != 0L && data.booking(id) == null) return
    val original by rememberDraft {
        val copied = data.booking(again)
        when {
            id != 0L -> BookingForm(data.booking(id)!!)
            copied != null -> data.bookings.again(copied, today)
            else -> BookingForm(
                newBooking(data.settings, date ?: today, clientId).let { if (studentId == null) it else it.withType(BookingType.LESSON, data.settings).copy(studentId = studentId) }
                    .let { if (start == null) it else it.withStart(start) },
                needsDate = date == null,
            )
        }
    }
    val newDay = id != 0L && again == id
    var form by rememberDraft { if (newDay) original.copy(booking = original.booking.copy(status = BookingStatus.CONFIRMED), needsDate = true) else original }
    var tried by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf(false) }
    // Set while asking whether invoices and contracts should follow: true when the rest of the run is changing too.
    var matching by rememberSaveable { mutableStateOf<Boolean?>(null) }
    fun edit(change: Booking.() -> Booking) { form = form.copy(booking = form.booking.change()) }

    // Number fields keep their own text, so filling them from elsewhere means starting them again.
    var refill by rememberSaveable { mutableIntStateOf(0) }
    var travelRefill by rememberSaveable { mutableIntStateOf(0) }
    val places = rememberPlaceLookup({ form.booking }, { form.needsDate }, onFill = { travelRefill++ }) { form = form.copy(booking = it) }
    val problem = if (tried) form.problem().ifEmpty { places.saveProblem } else ""

    val runChange = { if (id == 0L) RunChange(0, 0) else data.bookings.runChange(original.booking, form.withUnsaved()) }

    fun finished() = catchUp(original, form, data.booking(id)?.let { BookingForm(it) })

    fun followOn(wholeRun: Boolean): FollowOn {
        val before = data.booking(id) ?: return FollowOn()
        val finished = finished()
        val after = finished.withUnsaved()
        val later = if (wholeRun) data.bookings.laterInRun(before).map { it to it.withSameChange(before, after) } else emptyList()
        return data.followOn(listOf(before to after) + later, today, finished.newClient, finished.newPayer)
    }

    fun save(wholeRun: Boolean? = null, match: Boolean? = null) {
        tried = true
        if (form.problem().isNotEmpty() || saving || !places.readyToSave()) return
        if (wholeRun == null && !newDay && runChange().count > 0) {
            asking = true
            return
        }
        val followOn = followOn(wholeRun == true)
        if (match == null && !followOn.isEmpty) {
            matching = wholeRun == true
            return
        }
        saving = true
        val finished = finished()
        write(then = { saved: Long -> if (id == 0L) replaceWith(Routes.booking(saved)) else back() }) {
            save(finished, wholeRun == true, if (match == true) followOn else FollowOn())
        }
    }

    SaveWhenFound(places) { save() }

    Screen(
        if (id == 0L) "New booking" else if (newDay) "Choose another day" else "Edit booking", rememberDiscardGuard(form != original, ::back),
        bottomBar = {
            SaveBar(if (places.waiting) WAITING_LABEL else if (id != 0L) "Save" else if (form.everyWeeks > 0) "Add ${form.times} bookings" else "Add booking", problem = problem) { save() }
        },
    ) { padding ->
        val booking = form.booking
        val focus = LocalFocusManager.current
        ScrollBody(padding) {
            TypeOfBooking(booking) { type, words ->
                edit { (if (id == 0L) places.keepTravel(withType(type, data.settings)) else copy(type = type)).copy(otherType = words) }
                if (type != booking.type) refill++
            }
            // Nobody requests music for a lesson, but anything already chosen stays visible.
            if (booking.type != BookingType.LESSON || booking.genres.isNotBlank()) GenreOfMusic(booking) { edit { copy(genres = it) } }
            BookedBy(form, tried) { form = it }
            if (booking.type == BookingType.LESSON) StudentChoice(form, tried) { form = it }
            InvoiceGoesTo(form, tried) { form = it }
            Field(
                "Name for this booking (optional)", booking.title, { edit { copy(title = it) } },
                help = if (booking.title.isBlank()) "Leave empty to call it “${defaultTitle(form)}”" else "",
            )
            if (id == 0L) Definite(booking.status) { edit { copy(status = it) } }
            else ChoiceField("Status", booking.status, BookingStatus.entries, { it.label }, { edit { copy(status = it) } })
            Fee(form) { edit(it) }

            SectionTitle("When") {
                if (!form.needsDate) Text(booking.date.weekday(), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DateField("Date", booking.date, { form = form.copy(booking = booking.copy(date = it), needsDate = false) }, chosen = !form.needsDate)
            FieldPair(
                { TimeField("Start", booking.startMinute, { edit { withStart(it) } }, it) },
                { TimeField("Finish", booking.endMinute, { edit { copy(endMinute = it) } }, it) },
            )
            if (id == 0L) Repeat(form) { form = it }

            SectionTitle("Where")
            PlaceFields(places) { PastVenues(booking) { past -> places.usePast(past); focus.clearFocus() } }
            Field("Getting the harp in", booking.accessNotes, { edit { copy(accessNotes = it) } }, lines = 2, help = "Stairs, lifts, parking, and shade if you play outside")

            SectionTitle("Travel and setup")
            TravelNote(places)
            FieldPair(
                { key(refill, travelRefill) { IntField("Travel, one way", booking.travelMinutes, places::typeMinutes, it, 0..1440, "min") } },
                { key(refill) { IntField("Setup", booking.setupMinutes, { edit { copy(setupMinutes = it) } }, it, 0..1440, "min") } },
            )
            key(travelRefill) { KmField("Return trip", booking.returnKmTenths, places::typeKm, help = "Used for travel fees and your trip log") }
            Panel {
                DayPlan(booking)
                if (form.needsDate) return@Panel
                val clashes = remember(form, data.bookings, data.timeOff) {
                    if (booking.isActive) form.bookings(data.timeOff).flatMap { data.bookings.clashesWith(it) }.distinct() else emptyList()
                }
                val blocks = form.bookings(data.timeOff).map { it.timeBlock() }
                val phoneEvents = phoneEvents(Math.floorDiv(blocks.first().leave, DAY.toLong()), Math.floorDiv(blocks.last().home, DAY.toLong()))
                ClashText(clashes, if (booking.isActive) blocks.flatMap { phoneEvents.clashingWith(it) }.distinct() else emptyList())
                if (booking.isActive) OffText(form)
            }

            SectionTitle("On the day")
            // Lessons rarely need these, but anything already written stays visible.
            val lesson = booking.type == BookingType.LESSON
            if (!lesson || booking.runningOrder.isNotBlank()) {
                Field("Details", booking.runningOrder, { edit { copy(runningOrder = it) } }, lines = 4, help = "What happens when, such as 3:30 pm processional")
            }
            if (!lesson || booking.dressCode.isNotBlank()) Field("Dress code", booking.dressCode, { edit { copy(dressCode = it) } })
            Field("Notes", booking.notes, { edit { copy(notes = it) } }, lines = 3)

            if (id != 0L) TextButton(onClick = { deleting = true }) { Text("Delete booking", color = MaterialTheme.colorScheme.error) }
        }
    }
    if (asking) ChangeRunDialog(
        form.booking, runChange(), cancelling = original.booking.isActive && !form.booking.isActive, onOne = { asking = false; save(wholeRun = false) }, onLater = { asking = false; save(wholeRun = true) }, onDismiss = { asking = false },
    )
    matching?.let { wholeRun ->
        fun answer(match: Boolean) { matching = null; save(wholeRun, match) }
        val followOn = followOn(wholeRun)
        FollowOnDialog(followOn.size, data.describe(followOn), onChange = { answer(true) }, onLeave = { answer(false) }, onDismiss = { matching = null })
    }
    if (deleting) {
        val later = data.bookings.laterInRun(original.booking)
        val gig = if (data.gigOf(id) != null) "Its gig in $GIGS_TITLE goes with it, with the to-do list and sound gear. " else ""
        val kept = "${gig}Packing lists and set lists go too. Quotes, invoices, lesson notes and logged trips are kept. If it was called off, you can mark it as cancelled instead. $DELETED_NOTE"
        fun remove(gone: List<Booking>) {
            deleting = false
            val title = if (gone.size == 1) "Booking, ${data.titleOf(original.booking)}, ${original.booking.date.asShortDate(today)}" else "${gone.size} bookings, ${data.titleOf(original.booking)}"
            delete(title, then = ::backTwice) { deleteBookings(gone) }
        }
        if (later.isEmpty()) {
            ConfirmDialog("Delete this booking?", kept, "Delete", onConfirm = { remove(listOf(original.booking)) }, onDismiss = { deleting = false })
        } else {
            RunDialog(
                "Delete which ${original.booking.things()}?", kept, later.size,
                onOne = { remove(listOf(original.booking)) }, onLater = { remove(later + original.booking) }, onDismiss = { deleting = false },
            )
        }
    }
}

private fun HarpyScope.defaultTitle(form: BookingForm): String {
    val lesson = form.booking.type == BookingType.LESSON
    val new = form.newStudent.takeIf { lesson }?.trim()?.ifBlank { null } ?: (form.newClient ?: form.newPayer.takeIf { form.booking.clientId == null })?.name?.trim()?.ifBlank { null }
    return if (new != null) "${form.booking.typeName}, $new" else data.titleOf(form.booking.copy(title = "", studentId = form.booking.studentId.takeIf { lesson }))
}

private const val NEW_STUDENT = 0L

/** Whose lesson it is. They belong to a client, who may be a parent or the student themselves. */
@Composable
private fun HarpyScope.StudentChoice(form: BookingForm, tried: Boolean, onChange: (BookingForm) -> Unit) {
    val clientId = form.booking.clientId
    if (clientId == null && form.newClient == null) return
    val students = clientId?.let { data.studentsOf(it) }.orEmpty()
    ChoiceField(
        "Student", if (form.newStudent != null) NEW_STUDENT else form.booking.studentId, listOf(null) + students.map { it.id } + NEW_STUDENT,
        { id -> when (id) { null -> "No student chosen"; NEW_STUDENT -> "Add a student"; else -> data.student(id)?.name.orEmpty() } },
        { id -> onChange(form.copy(booking = form.booking.copy(studentId = id.takeIf { it != NEW_STUDENT }), newStudent = if (id == NEW_STUDENT) "" else null)) },
    )
    if (form.newStudent != null) Field(
        "Student's name", form.newStudent, { onChange(form.copy(newStudent = it)) }, capitals = KeyboardCapitalization.Words,
        help = "Use the client's own name if the lessons are for them", error = if (tried && form.newStudent.isBlank()) "Add the student's name." else "",
    )
}

/** Whoever arranged it, and who to talk to about the day. */
@Composable
private fun HarpyScope.BookedBy(form: BookingForm, tried: Boolean, onChange: (BookingForm) -> Unit) = ClientChoice(
    "Booked by", data.client(form.booking.clientId), "Choose a client", "Or add a new one",
    typing = form.newClient?.let { new ->
        { ClientBasics(new, { onChange(form.copy(newClient = it)) }, nameError = if (tried && new.name.isBlank()) "Add a name so you can find them again." else "") }
    },
) { close ->
    ClientPicker(
        data.clients,
        onPick = { onChange(form.withClient(it?.id, data.students)); close() },
        onNew = { onChange(form.withClient(null, emptyList()).copy(newClient = Client(name = it))); close() },
        onDismiss = close, students = data.students,
    )
}

/** For when a planner, an agency or a parent books, and somebody else pays. */
@Composable
private fun HarpyScope.InvoiceGoesTo(form: BookingForm, tried: Boolean, onChange: (BookingForm) -> Unit) = ClientChoice(
    "Invoice goes to", data.client(form.booking.invoiceClientId)?.takeIf { it.id != form.booking.clientId }, SAME_CLIENT, "Tap to send it to someone else",
    typing = form.newPayer?.let { new ->
        { PayerBasics(new, { onChange(form.copy(newPayer = it)) }, form.newClient, nameError = if (tried && new.name.isBlank()) "Add a name so you can find them again." else "") }
    },
) { close ->
    ClientPicker(
        data.clients,
        onPick = { onChange(form.withPayer(it?.id)); close() },
        onNew = { onChange(form.withPayer(null).copy(newPayer = Client(name = it))); close() },
        onDismiss = close, title = "Who gets the invoice?", same = SAME_CLIENT,
    )
}

private const val SAME_CLIENT = "The same client"

/** One of a booking's clients: who is [chosen], or else what [otherwise] says. [typing] has the fields for someone new, while there is one. */
@Composable
private fun ClientChoice(title: String, chosen: Client?, otherwise: String, hint: String, typing: (@Composable () -> Unit)?, picker: @Composable (close: () -> Unit) -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    SectionTitle(title) {
        if (typing != null) TextButton(onClick = { picking = true }) { Text("Choose another") }
    }
    if (typing != null) typing()
    else ListRow(chosen?.nameAndBusiness ?: otherwise, stop(), detail = if (chosen == null) hint else "Tap to change", onClick = { picking = true })
    if (picking) picker { picking = false }
}

/** For an enquiry, whose fee it is as well as what it is. Once it's confirmed, there is only the one that was agreed. */
@Composable
private fun HarpyScope.Fee(form: BookingForm, edit: (Booking.() -> Booking) -> Unit) {
    val booking = form.booking
    val enquiry = booking.status == BookingStatus.ENQUIRY
    SectionTitle("Fee")
    if (enquiry) ChoiceChips(booking.feeProposed, listOf(false, true), { if (it) "Proposed by the client" else "Quoted by me" }, { edit { copy(feeProposed = it) } })
    MoneyField(
        when { !enquiry -> "Fee"; booking.feeProposed -> "Fee the client proposed"; else -> "Fee I quoted" }, booking.feeCents ?: 0, { edit { copy(feeCents = it.takeIf { cents -> cents > 0 }) } },
        help = listOfNotNull(
            "For each one.".takeIf { booking.id == 0L && form.everyWeeks > 0 },
            if (enquiry && booking.feeCents == null) "Leave it empty if nobody has named a fee yet." else null,
            "Travel is extra.".takeIf { data.settings.travelFeeCentsPerKm > 0 && booking.returnKmTenths > 0 },
        ).joinToString(" "),
    )
}

/** Asked outright for a new booking, because Harpy treats the two very differently. */
@Composable
private fun Definite(status: BookingStatus, onChange: (BookingStatus) -> Unit) = Column {
    Text("Is it definite?", style = MaterialTheme.typography.titleSmall)
    ChoiceChips(status, listOf(BookingStatus.ENQUIRY, BookingStatus.CONFIRMED), { if (it == BookingStatus.ENQUIRY) "Only an enquiry" else "Confirmed" }, onChange)
    Text(
        if (status == BookingStatus.ENQUIRY) "Harpy keeps the time in your calendar, and reminds you if it goes quiet." else "Harpy helps you pack, get away on time and send the invoice.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun HarpyScope.Repeat(form: BookingForm, onChange: (BookingForm) -> Unit) {
    ChoiceField(
        "Repeats", form.everyWeeks, listOf(0, 1, 2, 4),
        { when (it) { 0 -> "Doesn't repeat"; 1 -> "Every week"; else -> "Every $it weeks" } }, { onChange(form.copy(everyWeeks = it)) },
    )
    if (form.everyWeeks == 0) return
    IntField("How many bookings", form.times, { onChange(form.copy(times = it)) }, range = 2..52)
    Text(
        (if (form.needsDate) "" else "The last one is on ${form.bookings(data.timeOff).last().date.asShortDate(today)}. ") + "You can change or cancel one on its own, or all the later ones together.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val daysOff = if (form.needsDate) emptyList() else form.daysOff(data.timeOff)
    if (daysOff.isNotEmpty()) SwitchRow(
        "Skip my time off", form.skipTimeOff, { onChange(form.copy(skipTimeOff = it)) },
        help = (if (form.skipTimeOff) "Nothing on " else "Includes ") + daysOff.asDates() + daysOff.mapNotNull { data.timeOff.on(it)?.name() }.distinct().joinToString(", ", " (", ")"),
    )
    var adding by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { adding = true }) { Text("Add holidays to skip") }
    if (adding) TimeOffDialog(null, start = if (form.needsDate) today else form.booking.date) { adding = false }
}

/** Says when a booking falls on a day the harpist meant to have off. */
@Composable
private fun HarpyScope.OffText(form: BookingForm) {
    val off = form.bookings(data.timeOff).mapNotNull { data.timeOff.on(it.date) }
    if (off.isEmpty()) return
    val name = off.first().name()
    Text(
        (if (form.everyWeeks == 0 || form.booking.id != 0L) "This is in your time off" else "${off.size} of these are in your time off") + if (name == "Time off") "." else ", $name.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.strings.warning,
    )
}

/** Offers venues played before, so the address, travel and access notes don't need typing again. */
@Composable
private fun HarpyScope.PastVenues(booking: Booking, onUse: (Booking) -> Unit) {
    val past = remember(booking.venue, data.bookings) { data.bookings.filter { it.id != booking.id }.pastVenues(booking.venue) }
        .filter { it.venue.trim() != booking.venue || (booking.address.isBlank() && it.address.isNotBlank()) }
    if (past.isEmpty()) return
    Column {
        Text("Played here before? Tap to fill in the address and travel.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        past.forEach { venue -> SuggestionChip(onClick = { onUse(venue) }, label = { Text(venue.venue) }) }
    }
}

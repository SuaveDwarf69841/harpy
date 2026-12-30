package app.harpy.feature.gigs

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.room.withTransaction
import app.harpy.data.Booking
import app.harpy.data.BookingType
import app.harpy.data.Gig
import app.harpy.data.GigKind
import app.harpy.data.GigTask
import app.harpy.data.HarpyData
import app.harpy.data.HarpyDb
import app.harpy.data.kindName
import app.harpy.data.ownWords
import app.harpy.data.pastGigKinds
import app.harpy.domain.asRelativeDate
import app.harpy.domain.asShortDate
import app.harpy.feature.bookings.deleteBookings
import app.harpy.feature.maps.PlaceFields
import app.harpy.feature.maps.SaveWhenFound
import app.harpy.feature.maps.TravelNote
import app.harpy.feature.maps.WAITING_LABEL
import app.harpy.feature.maps.rememberPlaceLookup
import app.harpy.feature.undo.DELETED_NOTE
import app.harpy.ui.ChoiceChips
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.DateField
import app.harpy.ui.Field
import app.harpy.ui.FieldPair
import app.harpy.ui.HarpyScope
import app.harpy.ui.IntField
import app.harpy.ui.ListRow
import app.harpy.ui.OtherField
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
import kotlinx.serialization.Serializable

/** A gig as it is filled in, with the booking that puts it in the calendar. */
@Serializable
data class GigForm(val gig: Gig, val booking: Booking, val needsDate: Boolean = false)

/** Doors open this long before the music, until the harpist says otherwise. */
private const val DOORS_BEFORE = 30

/** Somewhere to start: the same place and times as the last gig of this kind, which is never invoiced and has no travel until it is given some. */
fun HarpyData.newGig(kind: GigKind, otherKind: String, today: Long): GigForm {
    val last = gigToFollow(kind, otherKind)
    val before = booking(last?.bookingId)
    val booking = Booking(
        title = before?.title.orEmpty(), type = BookingType.EVENT, date = today, noCharge = true,
        startMinute = before?.startMinute ?: (18 * 60), endMinute = before?.endMinute ?: (21 * 60),
        venue = before?.venue.orEmpty(), address = before?.address.orEmpty(), travelMinutes = before?.travelMinutes ?: 0, setupMinutes = before?.setupMinutes ?: 0,
        returnKmTenths = before?.returnKmTenths ?: 0, accessNotes = before?.accessNotes.orEmpty(),
    )
    return GigForm(Gig(bookingId = 0, kind = kind, otherKind = otherKind, doorsMinute = if (last != null) last.doorsMinute else maxOf(0, booking.startMinute - DOORS_BEFORE), tickets = last?.tickets ?: 0), booking, needsDate = true)
}

/** Saves a new gig with its booking and its to-do list, and returns its id. A booking that is already in the calendar is left as it is. */
suspend fun HarpyDb.addGig(form: GigForm, tasks: List<GigTask>): Long = withTransaction {
    val booking = form.booking
    val bookingId = if (booking.id != 0L) booking.id else bookings().save(booking.copy(title = booking.title.trim().ifEmpty { form.gig.kindName }, venue = booking.venue.trim(), address = booking.address.trim()))
    val gig = gigs().save(form.gig.trimmed().copy(id = 0, bookingId = bookingId))
    gigs().saveTasks(tasks.map { it.copy(id = 0, gigId = gig) })
    gig
}

private fun Gig.trimmed() = copy(otherKind = ownWords(kind == GigKind.OTHER, otherKind))

/** [id] 0 plans a new gig, for [bookingId] if it is in the calendar already. */
@Composable
fun HarpyScope.EditGigScreen(id: Long, bookingId: Long?) {
    if (id == 0L) { NewGigScreen(bookingId); return }
    val stored = data.gig(id) ?: return
    val booking = data.booking(stored.bookingId) ?: return
    val original by rememberDraft { stored }
    var draft by rememberDraft { original }
    var saving by remember { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }

    fun save() {
        if (saving) return
        saving = true
        val edited = catchUp(original, draft, stored).trimmed()
        write<Long>(then = { back() }) { gigs().save(edited) }
    }

    Screen("Edit gig", rememberDiscardGuard(draft != original, ::back), bottomBar = { SaveBar { save() } }) { padding ->
        ScrollBody(padding) {
            KindFields(draft) { draft = it }
            ListRow(
                "Name, date, times and venue", detail = "${data.titleOf(booking)}, ${booking.date.asRelativeDate(today)}. The to-do list moves with the date.",
                onClick = { go(Routes.editBooking(booking.id)) },
            )
            DoorsFields(draft, booking.startMinute) { draft = it }
            TicketsField(draft) { draft = it }
            TextButton(onClick = { deleting = true }) { Text("Delete gig", color = MaterialTheme.colorScheme.error) }
        }
    }
    if (deleting) ConfirmDialog(
        "Delete this gig?", "Its to-do list, sound gear and ticket numbers go, and so does its booking, with the set list and packing list. Musicians and demos stay. $DELETED_NOTE",
        "Delete", onDismiss = { deleting = false },
        onConfirm = { deleting = false; delete("Gig, ${data.titleOf(booking)}, ${booking.date.asShortDate(today)}", then = ::backTwice) { deleteBookings(listOf(booking)) } },
    )
}

@Composable
private fun HarpyScope.NewGigScreen(bookingId: Long?) {
    val original by rememberDraft {
        val given = data.booking(bookingId)
        data.newGig(GigKind.FOLK_IN_THE_YARD, "", today).let { if (given == null) it else it.copy(gig = it.gig.copy(doorsMinute = null), booking = given, needsDate = false) }
    }
    var form by rememberDraft { original }
    var tried by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val booking = form.booking
    val known = booking.id != 0L
    val places = rememberPlaceLookup({ form.booking }, { form.needsDate }) { form = form.copy(booking = it) }
    val problem = if (!tried) "" else if (form.needsDate) "Choose a date. You can change it later, and the to-do list moves with it." else places.saveProblem

    fun save() {
        tried = true
        if (form.needsDate || saving || !places.readyToSave()) return
        saving = true
        val tasks = fitted(data.startingTasks(form.gig.kind, form.gig.otherKind), (booking.date - today).toInt())
        val made = form
        write(then = { saved: Long -> replaceWith(Routes.gig(saved)) }) { addGig(made, tasks) }
    }

    SaveWhenFound(places) { save() }

    Screen("Plan a gig", rememberDiscardGuard(form != original, ::back), bottomBar = { SaveBar(if (places.waiting) WAITING_LABEL else "Make the plan", problem) { save() } }) { padding ->
        ScrollBody(padding) {
            KindFields(form.gig) { changed ->
                val kindChanged = changed.kind != form.gig.kind
                // Nothing typed about the gig is lost by changing what it is called.
                form = if (kindChanged && !known && booking == data.newGig(form.gig.kind, form.gig.otherKind, today).booking) data.newGig(changed.kind, changed.otherKind, today) else form.copy(gig = changed)
            }
            if (known) ListRow(data.titleOf(booking), detail = "Already in your calendar", trailing = booking.date.asRelativeDate(today))
            else {
                Field(
                    "Name (optional)", booking.title, { form = form.copy(booking = booking.copy(title = it)) }, capitals = KeyboardCapitalization.Words,
                    help = if (booking.title.isBlank()) "Leave empty to call it “${form.gig.kindName}”" else "",
                )
                SectionTitle("When")
                DateField("Date", booking.date, { form = form.copy(booking = booking.copy(date = it), needsDate = false) }, chosen = !form.needsDate)
                FieldPair(
                    { TimeField("Music starts", booking.startMinute, { form = form.copy(booking = booking.copy(startMinute = it), gig = form.gig.copy(doorsMinute = form.gig.doorsMinute?.let { doors -> maxOf(0, doors + it - booking.startMinute) })) }, it) },
                    { TimeField("Finishes", booking.endMinute, { form = form.copy(booking = booking.copy(endMinute = it)) }, it) },
                )
            }
            DoorsFields(form.gig, booking.startMinute) { form = form.copy(gig = it) }
            if (!known) {
                SectionTitle("Where")
                PlaceFields(places, venueHelp = "Leave it empty if you haven't chosen one yet")
                TravelNote(places, offers = false)
            }
            SectionTitle("To-do list")
            val last = data.gigToFollow(form.gig.kind, form.gig.otherKind)
            val tasks = data.startingTasks(form.gig.kind, form.gig.otherKind)
            val before = data.booking(last?.bookingId)
            Text(
                "Starts with ${tasks.size} things to do, each with a date to do it by. " +
                    (if (before != null) "They come from ${data.titleOf(before)} on ${before.date.asShortDate(today)}, with the times you set for it. " else "") +
                    "You can change, add and remove them afterwards." +
                    if (!form.needsDate && booking.date > today && tasks.maxOf { it.daysBefore } > booking.date - today) " There is less time than usual, so Harpy brings the dates closer together to fit." else "",
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HarpyScope.KindFields(gig: Gig, onChange: (Gig) -> Unit) {
    ChoiceChips(gig.kind, GigKind.entries, { it.label }, { onChange(gig.copy(kind = it)) })
    if (gig.kind == GigKind.OTHER) OtherField("What kind of gig", gig.otherKind, { onChange(gig.copy(otherKind = it)) }, data.pastGigKinds(), example = "an album launch")
}

@Composable
private fun DoorsFields(gig: Gig, start: Int, onChange: (Gig) -> Unit) {
    SwitchRow(
        "Doors open before the music", gig.doorsMinute != null, { onChange(gig.copy(doorsMinute = if (it) maxOf(0, start - DOORS_BEFORE) else null)) },
        help = "Jobs on the day are timed to be finished by then",
    )
    if (gig.doorsMinute != null) TimeField("Doors open", gig.doorsMinute, { onChange(gig.copy(doorsMinute = it)) })
}

@Composable
private fun TicketsField(gig: Gig, onChange: (Gig) -> Unit) = IntField("How many tickets there are", gig.tickets, { onChange(gig.copy(tickets = it)) }, help = "Leave it at 0 if there is no limit")

/** A field for a web address that says when it isn't one. */
@Composable
internal fun LinkField(label: String, link: String, onChange: (String) -> Unit, tried: Boolean, help: String = "") = Field(
    label, link, onChange, keyboard = KeyboardType.Uri, help = help, error = if (tried && webLink(link) == null) "That doesn't look like a web address. Copy the link from the website and paste it here." else "",
)

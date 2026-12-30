package app.harpy.feature.invoices

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.HarpyData
import app.harpy.data.Invoice
import app.harpy.data.ownWords
import app.harpy.data.pastCalls
import app.harpy.domain.asTime
import app.harpy.domain.timeBlock
import app.harpy.feature.paper.PaperFact
import app.harpy.ui.FieldPair
import app.harpy.ui.HarpyScope
import app.harpy.ui.IntField
import app.harpy.ui.OtherField
import app.harpy.ui.SectionTitle
import app.harpy.ui.TimeDialog
import app.harpy.ui.TimeField

/*
 * How many calls a quote or invoice is for, and the times on the day. A call is one time the harpist
 * was wanted: a rehearsal, a show or something else. The client sees all of this listed under what
 * the invoice is for, and none of it changes the price.
 */

private const val DAY = 24 * 60

/** One set. An [end] at or before [start] is after midnight, as in a booking, and the same time as [start] means nobody has said. */
data class SetTime(val start: Int, val end: Int) {
    val text: String get() = start.asTime() + if (end == start) "" else " to ${end.asTime()}"
}

private val STORED_SET = Regex("(\\d{1,4})-(\\d{1,4})")

val Invoice.sets: List<SetTime> get() = STORED_SET.findAll(setTimes).map { SetTime(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }.toList()
fun Invoice.withSets(sets: List<SetTime>): Invoice = copy(setTimes = sets.joinToString(",") { "${it.start}-${it.end}" })

/** "3 rehearsals", or "8 (3 rehearsals and 5 shows)" when there is more than one kind. */
fun Invoice.callsText(): String {
    fun some(count: Int, one: String, many: String) = if (count > 0) "$count ${if (count == 1) one else many}" else null
    val other = ownWords(true, otherCallsName)
    val kinds = listOfNotNull(some(rehearsals, "rehearsal", "rehearsals"), some(shows, "show", "shows"), some(otherCalls, other.ifEmpty { "other call" }, other.ifEmpty { "other calls" }))
    return kinds.singleOrNull() ?: if (kinds.isEmpty()) "" else "${rehearsals + shows + otherCalls} (${kinds.asSentence()})"
}

private fun Invoice.timeFacts(): List<PaperFact> = listOfNotNull(
    callMinute?.let { PaperFact("Call time", it.asTime()) },
    soundCheckMinute?.let { PaperFact("Sound check", it.asTime()) },
    sets.takeIf { it.isNotEmpty() }?.let { sets -> PaperFact(if (sets.size > 1) "Set times" else "Set time", sets.joinToString("\n") { it.text }) },
)

/** What the client sees of it. */
fun Invoice.workFacts(): List<PaperFact> = listOfNotNull(callsText().ifEmpty { null }?.let { PaperFact("Calls", it) }) + timeFacts()

/** "call time 2:00 pm, set times 3:00 pm to 3:45 pm and 4:00 pm to 5:00 pm" */
internal fun Invoice.timesInSentence(): String = timeFacts().joinToString { "${it.label.lowercase()} ${it.value.replace("\n", " and ")}" }

/**
 * The times once the booking they were for has changed from [before] to [after]. They all move with
 * the start of it. If the first set wasn't when the booking started they are the harpist's own, and stay.
 */
internal fun Invoice.following(before: Booking, after: Booking): Invoice {
    val now = sets
    if (now.firstOrNull()?.start != before.startMinute) return this
    fun Int.moved() = Math.floorMod(this + after.startMinute - before.startMinute, DAY)
    return copy(callMinute = callMinute?.moved(), soundCheckMinute = soundCheckMinute?.moved())
        .withSets(now.mapIndexed { i, set -> SetTime(set.start.moved(), if (i == now.lastIndex && set.end == before.endMinute) after.endMinute else set.end.moved()) })
}

// What to start each one from

/** What it is for, or the first of several. A new booking has times to start from too. */
private fun HarpyData.bookingFor(form: InvoiceForm): Booking =
    (listOf(form.invoice.bookingId) + form.covers).mapNotNull(::booking).minByOrNull { it.timeBlock().start } ?: Booking(date = form.invoice.issueDate)

private const val USUALLY_EARLY = 60
private const val BETWEEN_SETS = 15

internal fun HarpyData.likelyCall(form: InvoiceForm): Int = bookingFor(form).run { Math.floorMod(startMinute - if (setupMinutes > 0) setupMinutes else USUALLY_EARLY, DAY) }
internal fun HarpyData.likelySoundCheck(form: InvoiceForm): Int = Math.floorMod(bookingFor(form).startMinute - USUALLY_EARLY / 2, DAY)

/** The first set is the booking itself. Another follows a short break, and is as long as the one before it. */
internal fun HarpyData.nextSet(form: InvoiceForm): SetTime {
    val last = form.invoice.sets.lastOrNull() ?: return bookingFor(form).run { SetTime(startMinute, endMinute) }
    val start = (last.end + BETWEEN_SETS) % DAY
    return SetTime(start, (start + Math.floorMod(last.end - last.start, DAY)) % DAY)
}

private enum class Clock { CALL, SOUND_CHECK }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HarpyScope.CallsAndTimes(form: InvoiceForm, onChange: (InvoiceForm) -> Unit) {
    val invoice = form.invoice
    val sets = invoice.sets
    var asking by rememberSaveable { mutableStateOf<Clock?>(null) }
    // Stays once it's there, because clearing the field to type another number makes it 0 for a moment.
    var showsOther by rememberSaveable { mutableStateOf(invoice.otherCalls > 0) }
    fun change(change: Invoice.() -> Invoice) = onChange(form.edit(change))

    SectionTitle("Calls and times")
    Hint("Your client sees these on the ${if (form.isQuote) "quote" else "invoice"}. They don't change the price.")
    FieldPair(
        { modifier -> IntField("Rehearsals", invoice.rehearsals, { change { copy(rehearsals = it) } }, modifier, range = 0..MOST_CALLS) },
        { modifier -> IntField("Shows", invoice.shows, { change { copy(shows = it) } }, modifier, range = 0..MOST_CALLS) },
    )
    if (showsOther) {
        IntField("Other calls", invoice.otherCalls, { change { copy(otherCalls = it) } }, range = 0..MOST_CALLS)
        if (invoice.otherCalls > 0) OtherField(
            "What were they?", invoice.otherCallsName, { change { copy(otherCallsName = it) } }, data.pastCalls(), otherwise = "other calls", example = "recording sessions", capitals = KeyboardCapitalization.None,
        )
    }
    invoice.callMinute?.let { minute ->
        Removable("Remove call time", { change { copy(callMinute = null) } }) { TimeField("Call time", minute, { change { copy(callMinute = it) } }) }
    }
    invoice.soundCheckMinute?.let { minute ->
        Removable("Remove sound check", { change { copy(soundCheckMinute = null) } }) { TimeField("Sound check", minute, { change { copy(soundCheckMinute = it) } }) }
    }
    sets.forEachIndexed { i, set ->
        fun replace(with: SetTime) = change { withSets(sets.take(i) + with + sets.drop(i + 1)) }
        val name = if (sets.size > 1) "Set ${i + 1}" else "Set"
        Removable("Remove ${name.lowercase()}", { change { withSets(sets.take(i) + sets.drop(i + 1)) } }) {
            FieldPair(
                { modifier -> TimeField("$name starts", set.start, { replace(set.copy(start = it)) }, modifier) },
                { modifier -> TimeField("$name ends", set.end, { replace(set.copy(end = it)) }, modifier) },
            )
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (invoice.callMinute == null) AddButton("Call time") { asking = Clock.CALL }
        if (invoice.soundCheckMinute == null) AddButton("Sound check") { asking = Clock.SOUND_CHECK }
        AddButton(if (sets.isEmpty()) "Set time" else "Another set") { change { withSets(sets + data.nextSet(form)) } }
        if (!showsOther) AddButton("Other calls") { showsOther = true }
    }

    when (asking) {
        Clock.CALL -> TimeDialog("Call time", data.likelyCall(form), { change { copy(callMinute = it) }; asking = null }) { asking = null }
        Clock.SOUND_CHECK -> TimeDialog("Sound check", data.likelySoundCheck(form), { change { copy(soundCheckMinute = it) }; asking = null }) { asking = null }
        null -> Unit
    }
}

private const val MOST_CALLS = 999

@Composable
private fun Removable(label: String, onRemove: () -> Unit, content: @Composable () -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    Box(Modifier.weight(1f)) { content() }
    IconButton(onClick = onRemove, Modifier.padding(top = 4.dp)) { Icon(Icons.Outlined.Close, label) }
}

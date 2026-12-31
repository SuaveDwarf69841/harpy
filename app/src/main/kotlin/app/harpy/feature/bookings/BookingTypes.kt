package app.harpy.feature.bookings

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.room.withTransaction
import app.harpy.data.Booking
import app.harpy.data.BookingType
import app.harpy.data.HarpyDb
import app.harpy.data.OwnBookingType
import app.harpy.data.TypeChoice
import app.harpy.data.called
import app.harpy.data.choiceOf
import app.harpy.data.pastBookingTypes
import app.harpy.data.typeChoices
import app.harpy.feature.expenses.SmallNote
import app.harpy.feature.expenses.Suggestions
import app.harpy.ui.ChoiceChips
import app.harpy.ui.Field
import app.harpy.ui.FormDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.OtherField

/** What kind of booking it is, from a list that the harpist can add to. [onChange] is given the type, and the words for an "Other". */
@Composable
internal fun HarpyScope.TypeOfBooking(booking: Booking, onChange: (BookingType, String) -> Unit) {
    // One that was just added or renamed shows at once. The records come back with it a moment later.
    var types by remember(data.ownBookingTypes) { mutableStateOf(data.ownBookingTypes) }
    // What is being typed under "Other" may be the name of one in the list for a moment, and has to stay under it.
    var typing by rememberSaveable { mutableStateOf(false) }
    // The name of the one being edited, or nothing for a new one.
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val choices = types.typeChoices()
    val other = TypeChoice(BookingType.OTHER)
    val chosen = if (typing) TypeChoice(booking.type) else choices.choiceOf(booking)

    fun choose(choice: TypeChoice) {
        typing = choice == other
        // Words that were typed are still there after trying another type. A name from the list isn't left behind.
        onChange(choice.type, if (choice.isOwn) choice.words else if (chosen.isOwn) "" else booking.otherType)
    }
    fun change(edit: List<OwnBookingType>.() -> List<OwnBookingType>) {
        types = types.edit()
        write { changeOwnTypes(edit) }
    }

    ChoiceChips(chosen, choices, { it.name }, ::choose) { AddChip("Add gig") { editing = "" } }
    if (chosen.isOwn) TextButton(onClick = { editing = chosen.words }) { Text("Rename or delete this gig type") }
    if (chosen == other) OtherField(
        // Without a capital, for the same reason as the name of one in the list.
        "What kind of booking", booking.otherType, { typing = true; onChange(BookingType.OTHER, it) }, data.pastBookingTypes(),
        example = "a recording session", capitals = KeyboardCapitalization.None,
    )
    editing?.let { old ->
        OwnNameDialog(
            // Typed without a capital, because it can end up in the middle of a sentence to the client.
            "gig type", "What kind of gig", example = "corporate event", KeyboardCapitalization.None,
            old, start = if (old.isEmpty() && chosen == other) booking.otherType else old, { choices.called(it)?.name }, data.pastBookingTypes(),
            onSave = { name ->
                editing = null
                val known = choices.called(name)
                when {
                    old.isNotEmpty() -> change { renaming(old, name) }
                    known == null -> change { adding(name) }
                }
                choose(if (old.isEmpty() && known != null) known else TypeChoice(BookingType.OTHER, name))
            },
            onDelete = {
                editing = null
                delete("Gig type, ${TypeChoice(BookingType.OTHER, old).name}") { bookings().run { deleteOwnTypes(ownTypes().filter { it.isCalled(old) }) } }
            },
            onClose = { editing = null },
        )
    }
}

/** The last of the chips in a list that the harpist can add to. */
@Composable
internal fun AddChip(text: String, onClick: () -> Unit) =
    AssistChip(onClick, label = { Text(text) }, leadingIcon = { Icon(Icons.Filled.Add, null, Modifier.size(AssistChipDefaults.IconSize)) })

/**
 * Adds a name to one of the harpist's lists of [what], or changes the [old] one. [called] finds a name
 * that is there already, as the list has it. Adding one of those only chooses it.
 */
@Composable
internal fun OwnNameDialog(
    what: String, label: String, example: String, capitals: KeyboardCapitalization, old: String, start: String, called: (String) -> String?, past: List<String>,
    onSave: (String) -> Unit, onDelete: () -> Unit, onClose: () -> Unit,
) {
    val isNew = old.isEmpty()
    var name by rememberSaveable { mutableStateOf(start) }
    var tried by rememberSaveable { mutableStateOf(false) }
    val same = called(name)
    val problem = when {
        name.isBlank() -> "Give it a name"
        !isNew && same != null && same != called(old) -> "“$same” is in the list already"
        else -> ""
    }
    FormDialog(
        if (isNew) "Add a $what" else "Edit $what", onSave = { tried = true; if (problem.isEmpty()) onSave(name.trim()) }, onClose = onClose,
        save = if (isNew) "Add" else "Save", onDelete = if (isNew) null else onDelete,
    ) {
        Field(
            label, name, { name = it }, capitals = capitals, error = if (tried) problem else "",
            help = if (isNew) "Such as $example. It stays in the list for next time." else "",
        )
        if (isNew) Suggestions(past.filter { it.contains(name.trim(), ignoreCase = true) && !it.equals(name.trim(), ignoreCase = true) }.take(3), { it }) { name = it }
        else SmallNote("Bookings you've already made won't change.")
    }
}

private fun OwnBookingType.isCalled(other: String) = name.trim().lowercase() == other.trim().lowercase()

/** The list with a new type at the end. */
internal fun List<OwnBookingType>.adding(name: String): List<OwnBookingType> = this + OwnBookingType(name = name, position = (maxOfOrNull { it.position } ?: -1) + 1)

/** One that was added on two devices is there twice, and both take the new name. */
internal fun List<OwnBookingType>.renaming(old: String, name: String): List<OwnBookingType> = map { if (it.isCalled(old)) it.copy(name = name) else it }

internal suspend fun HarpyDb.changeOwnTypes(edit: List<OwnBookingType>.() -> List<OwnBookingType>) = withTransaction { bookings().saveOwnTypes(bookings().ownTypes().edit()) }

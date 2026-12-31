package app.harpy.ui

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import app.harpy.domain.asLongDate
import app.harpy.domain.asTime
import app.harpy.domain.parseCents
import app.harpy.domain.parseTenths
import app.harpy.domain.tenthsText
import java.util.Locale

/** Fields sit on a white slip with one line under it, which thickens where you are typing. */
@Composable
fun fieldColors(): TextFieldColors {
    val colors = MaterialTheme.colorScheme
    return TextFieldDefaults.colors(
        focusedContainerColor = colors.surfaceContainerLow, unfocusedContainerColor = colors.surfaceContainerLow,
        disabledContainerColor = colors.surfaceContainerLow, errorContainerColor = colors.surfaceContainerLow,
        unfocusedIndicatorColor = colors.outline, focusedLabelColor = colors.primary,
    )
}

/** Two short fields side by side, or one under the other when the text is large. Pass each its modifier. */
@Composable
fun FieldPair(first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) {
    if (LocalDensity.current.fontScale > LARGE_TEXT) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { first(Modifier); second(Modifier) }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { first(Modifier.weight(1f)); second(Modifier.weight(1f)) }
    }
}

/** Text input. [error] shows in red under the field; [help] shows there otherwise. */
@Composable
fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    lines: Int = 1,
    keyboard: KeyboardType = KeyboardType.Text,
    capitals: KeyboardCapitalization = KeyboardCapitalization.Sentences,
    help: String = "",
    error: String = "",
) {
    val under = error.ifBlank { help }
    val typing = typing(value, onChange) { TextRange(it.length) }
    TextField(
        colors = fieldColors(),
        value = typing.value, onValueChange = typing.onChange, modifier = modifier.fillMaxWidth().then(typing.step.modifier), label = { Text(label) },
        singleLine = lines == 1, minLines = lines, maxLines = if (lines == 1) 1 else lines + 6,
        isError = error.isNotBlank(),
        supportingText = if (under.isBlank()) null else ({ Text(under) }),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, capitalization = if (keyboard == KeyboardType.Text) capitals else KeyboardCapitalization.None, imeAction = if (lines == 1) typing.step.button else ImeAction.Default),
        keyboardActions = typing.step.actions,
    )
}

private class Typing(val value: TextFieldValue, val onChange: (TextFieldValue) -> Unit, val step: Step)

/** Keeps the cursor beside the [text], so that [arrive] can put it somewhere useful when the keyboard's button brings someone here. */
@Composable
private fun typing(text: String, onChange: (String) -> Unit, arrive: (String) -> TextRange): Typing {
    var typed by remember { mutableStateOf(TextFieldValue(text)) }
    // Two quick key presses can both come before [text] catches up.
    var last by remember(text) { mutableStateOf(text) }
    val value = if (typed.text == text) typed else typed.copy(text = text)
    return Typing(value, { typed = it; if (it.text != last) { last = it.text; onChange(it.text) } }, step { typed = value.copy(selection = arrive(text)) })
}

/** Keeps exactly what was typed while reporting the parsed value; unreadable text reports null. */
@Composable
private fun NumberField(
    label: String, initial: String, onText: (String) -> Unit, modifier: Modifier, keyboard: KeyboardType,
    help: String, error: String, prefix: String = "", suffix: String = "",
) {
    var text by rememberSaveable { mutableStateOf(initial) }
    val under = error.ifBlank { help }
    // All of a number is selected, because it is usually replaced and not added to.
    val typing = typing(text, { text = it; onText(it) }) { TextRange(0, it.length) }
    TextField(
        colors = fieldColors(),
        value = typing.value, onValueChange = { typing.onChange(it.withoutLeadingZeros()) }, modifier = modifier.fillMaxWidth().then(typing.step.modifier), label = { Text(label) },
        singleLine = true, isError = error.isNotBlank(),
        prefix = if (prefix.isEmpty()) null else ({ Text(prefix) }), suffix = if (suffix.isEmpty()) null else ({ Text(suffix) }),
        supportingText = if (under.isBlank()) null else ({ Text(under) }),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = typing.step.button), keyboardActions = typing.step.actions,
    )
}

/** Someone who types 25 after the 0 that was there means 25, not 025. */
private fun TextFieldValue.withoutLeadingZeros(): TextFieldValue {
    val extra = LEADING_ZEROS.find(text)?.value?.length ?: return this
    return TextFieldValue(text.drop(extra), TextRange(maxOf(0, selection.start - extra), maxOf(0, selection.end - extra)))
}

private val LEADING_ZEROS = Regex("^0+(?=\\d)")

/*
 * The number fields below read their value once, when first shown. To put a new value in from
 * outside, such as after choosing a package, wrap the field in key(something) { ... }.
 */

/** Money input. An empty or unreadable field reports 0. */
@Composable
fun MoneyField(
    label: String, cents: Long, onChange: (Long) -> Unit, modifier: Modifier = Modifier,
    help: String = "", error: String = "", allowNegative: Boolean = false,
) = NumberField(
    label, if (cents == 0L) "" else "%s%d.%02d".format(Locale.ENGLISH, if (cents < 0) "-" else "", kotlin.math.abs(cents) / 100, kotlin.math.abs(cents) % 100),
    { text -> onChange((parseCents(text) ?: 0).let { if (allowNegative) it else maxOf(0, it) }) },
    modifier, if (allowNegative) KeyboardType.Text else KeyboardType.Decimal, help, error, prefix = "$",
)

/** Whole number input, kept inside [range]. An empty field reports the lowest value. */
@Composable
fun IntField(
    label: String, value: Int, onChange: (Int) -> Unit, modifier: Modifier = Modifier,
    range: IntRange = 0..9_999, suffix: String = "", help: String = "", error: String = "",
) = NumberField(
    label, value.toString(), { text -> onChange((text.trim().toLongOrNull() ?: range.first.toLong()).coerceIn(range.first.toLong(), range.last.toLong()).toInt()) },
    modifier, KeyboardType.Number, help, error, suffix = suffix,
)

/** Distance input in kilometres; reports tenths. */
@Composable
fun KmField(label: String, tenths: Long, onChange: (Long) -> Unit, modifier: Modifier = Modifier, help: String = "", error: String = "") = NumberField(
    label, if (tenths == 0L) "" else tenthsText(tenths).replace(",", ""), { onChange(parseTenths(it) ?: 0) },
    modifier, KeyboardType.Decimal, help, error, suffix = "km",
)

/**
 * Looks like a text field, acts like a button. Used by everything that opens a picker. A screen
 * reader hears one button with the label and the choice, not a text box that can't be typed in.
 */
@Composable
private fun PickerField(label: String, value: String, modifier: Modifier, error: String = "", icon: ImageVector = Icons.Filled.ArrowDropDown, onClick: () -> Unit) {
    Box(modifier.then(stop())) {
        TextField(
            colors = fieldColors(),
            value = value, onValueChange = {}, readOnly = true, label = { Text(label) }, modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
            singleLine = LocalDensity.current.fontScale <= LARGE_TEXT, isError = error.isNotBlank(), supportingText = if (error.isBlank()) null else ({ Text(error) }),
            trailingIcon = { Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        )
        Box(
            Modifier.matchParentSize().clickable(onClickLabel = "Change", role = Role.DropdownList, onClick = onClick).semantics {
                this[SemanticsProperties.Text] = listOf(label, value, error).filter { it.isNotBlank() }.map(::AnnotatedString)
            },
        )
    }
}

/** With [chosen] false, [day] is only where the calendar opens. */
@Composable
fun DateField(label: String, day: Long, onChange: (Long) -> Unit, modifier: Modifier = Modifier, chosen: Boolean = true) {
    var open by rememberSaveable { mutableStateOf(false) }
    PickerField(label, if (chosen) day.asLongDate() else "Not chosen yet", modifier, icon = Icons.Outlined.CalendarMonth) { open = true }
    if (open) DayDialog(day, onPick = { onChange(it); open = false }, onDismiss = { open = false })
}

/** A month to choose a day from. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayDialog(day: Long, onPick: (Long) -> Unit, onDismiss: () -> Unit) {
    // The picker works in UTC midnights, which is exactly an epoch day.
    val state = rememberDatePickerState(initialSelectedDateMillis = day * DAY_MILLIS)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { state.selectedDateMillis?.let { onPick(Math.floorDiv(it, DAY_MILLIS)) } ?: onDismiss() }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) { DatePicker(state) }
}

private const val DAY_MILLIS = 86_400_000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeField(label: String, minute: Int, onChange: (Int) -> Unit, modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    PickerField(label, minute.asTime(), modifier, icon = Icons.Outlined.Schedule) { open = true }
    if (open) TimeDialog(label, minute, { onChange(it); open = false }) { open = false }
}

/** The clock by itself, for a time that hasn't been given yet. It starts at [minute]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeDialog(label: String, minute: Int, onPick: (Int) -> Unit, onClose: () -> Unit) {
    val state = rememberTimePickerState(minute / 60, minute % 60, is24Hour = false)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(label) },
        // Its clock and its am and pm buttons don't grow, so neither may the words in them.
        text = { LimitTextSize(1.3f) { TimePicker(state) } },
        confirmButton = { TextButton(onClick = { onPick(state.hour * 60 + state.minute) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

/** Choose one of [options] from a menu. For an optional choice, include null in the options. */
@Composable
fun <T> ChoiceField(label: String, value: T, options: List<T>, text: (T) -> String, onChange: (T) -> Unit, modifier: Modifier = Modifier, error: String = "") {
    var open by rememberSaveable { mutableStateOf(false) }
    Box(modifier) {
        PickerField(label, text(value), Modifier, error) { open = true }
        DropdownMenu(open, onDismissRequest = { open = false }, Modifier.heightIn(max = 420.dp)) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(text(option), style = MaterialTheme.typography.bodyLarge) }, onClick = { onChange(option); open = false })
            }
        }
    }
}

/** Short lists where every option should be visible at once. [add] goes after them, for a list that can be added to. */
@Composable
fun <T> ChoiceChips(value: T, options: List<T>, text: (T) -> String, onChange: (T) -> Unit, modifier: Modifier = Modifier, add: @Composable () -> Unit = {}) =
    ManyChips(options, { it == value }, text, onChange, modifier, add)

/** The same for a list where more than one can be chosen. [onTap] is also how to let go of one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ManyChips(options: List<T>, chosen: (T) -> Boolean, text: (T) -> String, onTap: (T) -> Unit, modifier: Modifier = Modifier, add: @Composable () -> Unit = {}) {
    FlowRow(modifier.then(stop()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            FilterChip(selected = chosen(option), onClick = { onTap(option) }, label = { Text(text(option)) })
        }
        add()
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, help: String = "") {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange).heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (help.isNotBlank()) Text(help, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onCheckedChange = null)
    }
}

/** One of several things to tick, for a list in a dialog. */
@Composable
fun TickRow(title: String, detail: String, ticked: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(ticked, role = Role.Checkbox, onValueChange = onChange).heightIn(min = 52.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Checkbox(ticked, onCheckedChange = null)
    Column {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

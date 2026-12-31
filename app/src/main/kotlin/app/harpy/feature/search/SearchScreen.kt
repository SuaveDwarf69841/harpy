package app.harpy.feature.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.domain.asShortDate
import app.harpy.domain.isActive
import app.harpy.feature.clients.StudentRow
import app.harpy.feature.clients.foundBy
import app.harpy.feature.clients.inOneLine
import app.harpy.feature.expenses.ExpenseRow
import app.harpy.feature.invoices.DocumentRow
import app.harpy.ui.EmptyState
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.ROW_GAP
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.SearchBox
import app.harpy.ui.SectionTitle
import app.harpy.ui.sideMargin
import app.harpy.ui.strings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Of each kind, before "Show all". */
private const val FEW = 5

/** Looks through every kind of record at once, for when all that is remembered is a venue or part of a name. */
@Composable
fun HarpyScope.SearchScreen() {
    var text by rememberSaveable { mutableStateOf("") }
    // The kinds to show in full. A new search starts short again.
    var full by rememberSaveable(text) { mutableStateOf(emptyList<String>()) }
    val index by produceState<SearchIndex?>(null, data, today) { value = withContext(Dispatchers.Default) { SearchIndex(data, today) } }
    val found = remember(index, text) { index?.find(text) }
    val box = remember { FocusRequester() }
    // Coming back from something that was found, the list matters more than the keyboard.
    LaunchedEffect(Unit) { if (text.isEmpty()) box.requestFocus() }

    Screen("Search", ::back) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            val side = sideMargin()
            SearchBox(text, { text = it }, "Names, venues, songs, amounts", Modifier.padding(start = side, end = side, top = 12.dp, bottom = 4.dp).focusRequester(box))
            LazyColumn(contentPadding = PaddingValues(start = side, end = side, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
                fun <T> group(title: String, of: List<T>, key: (T) -> Long, row: @Composable (T) -> Unit) = group(title, of, title in full, { full = full + title }, key, row)
                when {
                    text.isBlank() -> item { Hint("Finds clients, students, bookings, quotes, invoices, songs and expenses. You can use several words, such as a venue and a month.") }
                    text.trim().length < SearchIndex.LEAST || found == null -> {}
                    found.isEmpty -> item { EmptyState("Nothing found", "Try fewer words, or part of a word.") }
                    else -> {
                        group("Clients", found.clients, { it.id }) { ListRow(it.name, detail = data.foundBy(it, text)?.inOneLine ?: it.phone.ifBlank { it.email }, onClick = { go(Routes.client(it.id)) }) }
                        group("Students", found.students, { it.id }) { StudentRow(it) }
                        group("Bookings", found.bookings, { it.id }) { FoundBooking(it) }
                        group("Quotes and invoices", found.invoices, { it.invoice.id }) { DocumentRow(it) }
                        group("Songs", found.songs, { it.id }) { ListRow(it.title, detail = it.composer, onClick = { go(Routes.song(it.id)) }) }
                        group("Expenses", found.expenses, { it.id }) { ExpenseRow(it) }
                    }
                }
            }
        }
    }
}

private fun <T> LazyListScope.group(title: String, of: List<T>, all: Boolean, onAll: () -> Unit, key: (T) -> Long, row: @Composable (T) -> Unit) {
    if (of.isEmpty()) return
    // Hiding only one or two would be more trouble than showing them.
    val short = !all && of.size > FEW + 2
    item(key = title) { SectionTitle(title) }
    items(if (short) of.take(FEW) else of, key = { "$title ${key(it)}" }) { row(it) }
    if (short) item(key = "$title, all") { TextButton(onClick = onAll) { Text("Show all ${of.size}") } }
}

@Composable
private fun Hint(text: String) = Text(text, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun HarpyScope.FoundBooking(booking: Booking) = ListRow(
    data.titleOf(booking), detail = booking.venue, trailing = booking.date.asShortDate(today),
    trailingDetail = if (booking.status == BookingStatus.ENQUIRY || !booking.isActive) booking.status.label else "",
    string = if (booking.isActive) MaterialTheme.strings.of(booking.type) else MaterialTheme.colorScheme.outline,
    open = booking.status == BookingStatus.ENQUIRY, onClick = { go(Routes.booking(booking.id)) },
)

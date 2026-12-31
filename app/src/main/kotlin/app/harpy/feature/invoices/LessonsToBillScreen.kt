package app.harpy.feature.invoices

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.harpy.data.BookingType
import app.harpy.domain.asShortDate
import app.harpy.domain.asTime
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.EmptyState
import app.harpy.ui.FirstFew
import app.harpy.ui.HarpyScope
import app.harpy.ui.LabelledText
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.strings

/** Everyone who has had lessons that no invoice asks for yet. */
@Composable
fun HarpyScope.LessonsToBillScreen() {
    val waiting = data.lessonsToBill(today)
    val nobodys = data.lessonsWithoutClient(today)
    // The client whose lessons need no invoice, or 0 for the ones without a client.
    var settling by rememberSaveable { mutableStateOf<Long?>(null) }
    Screen("Lessons to invoice", ::back) { padding ->
        ScrollBody(padding) {
            if (waiting.isEmpty() && nobodys.isEmpty()) EmptyState("All invoiced", "Lessons from your calendar appear here once they've happened, until an invoice covers them.")
            waiting.forEach {
                Panel {
                    Text(it.client.name, style = MaterialTheme.typography.titleMedium)
                    LabelledText(it.count, it.lessons.map { lesson -> lesson.date }.asDates())
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { settling = it.client.id }) { Text("No invoice needed") }
                        TextButton(onClick = { go(Routes.editInvoice(clientId = it.client.id, toBill = true)) }) { Text("Make invoice") }
                    }
                }
            }
            if (nobodys.isNotEmpty()) {
                SectionTitle("No client chosen") { TextButton(onClick = { settling = 0 }) { Text("No invoice needed") } }
                Text("Choose who pays for these, and you can invoice them.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FirstFew(nobodys, "Show all ${nobodys.size}") {
                    ListRow(
                        data.titleOf(it), detail = it.startMinute.asTime(), trailing = it.date.asShortDate(today),
                        string = MaterialTheme.strings.of(BookingType.LESSON), onClick = { go(Routes.editBooking(it.id)) },
                    )
                }
            }
        }
    }
    val client = waiting.firstOrNull { it.client.id == settling }
    val lessons = client?.lessons ?: nobodys.takeIf { settling == 0L }.orEmpty()
    if (lessons.isNotEmpty()) {
        ConfirmDialog(
            "No invoice for ${if (lessons.size == 1) "this lesson" else "these ${lessonCount(lessons.size)}"}?",
            "Choose this if they were free, or ${client?.client?.name ?: "someone"} has already paid you another way. If you were paid, add it under Other income on the Tax tab, so that it counts. Harpy won't ask about them again, and you can change your mind on each booking.",
            "No invoice needed", onConfirm = { settling = null; write { bookings().setNoCharge(lessons.map { it.id }, true) } }, onDismiss = { settling = null },
        )
    }
}

/** Starts an invoice for this client's lessons, when there are any to charge for. Somebody else may be the one to charge. */
@Composable
fun HarpyScope.LessonsToBillRow(clientId: Long) = data.lessonsToBill(today).forEach { (payer, lessons) ->
    val theirs = if (payer.id == clientId) lessons else lessons.filter { it.clientId == clientId }
    if (theirs.isNotEmpty()) ListRow(
        "${lessonCount(theirs.size)} to invoice" + if (payer.id == clientId) "" else " to ${payer.name}", detail = theirs.map { it.date }.asDates(),
        string = MaterialTheme.strings.warning, onClick = { go(Routes.editInvoice(clientId = payer.id, toBill = true)) },
    )
}

package app.harpy.feature.invoices

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import app.harpy.data.BookingType
import app.harpy.ui.EmptyState
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.strings

/** Everyone who has had lessons that no invoice asks for yet. */
@Composable
fun HarpyScope.LessonsToBillScreen() = Screen("Lessons to invoice", ::back) { padding ->
    val waiting = data.lessonsToBill(today)
    ScrollBody(padding) {
        if (waiting.isEmpty()) {
            EmptyState("All invoiced", "Lessons from your calendar appear here once they've happened, until an invoice covers them.")
        } else {
            Text("Choose a client, and Harpy starts an invoice with their lessons and dates filled in.", style = MaterialTheme.typography.bodyLarge)
        }
        waiting.forEach {
            ListRow(
                it.client.name, detail = it.lessons.map { lesson -> lesson.date }.asDates(), trailing = it.count, string = MaterialTheme.strings.of(BookingType.LESSON),
                onClick = { go(Routes.editInvoice(clientId = it.client.id, toBill = true)) },
            )
        }
    }
}

/** Starts an invoice for this client's lessons, when there are any to charge for. */
@Composable
fun HarpyScope.LessonsToBillRow(clientId: Long) {
    val waiting = data.lessonsToBill(today).firstOrNull { it.client.id == clientId } ?: return
    ListRow(
        "${waiting.count} to invoice", detail = waiting.lessons.map { it.date }.asDates(),
        string = MaterialTheme.strings.warning, onClick = { go(Routes.editInvoice(clientId = clientId, toBill = true)) },
    )
}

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
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.EmptyState
import app.harpy.ui.HarpyScope
import app.harpy.ui.LabelledText
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.strings

/** Everyone who has had lessons that no invoice asks for yet. */
@Composable
fun HarpyScope.LessonsToBillScreen() {
    val waiting = data.lessonsToBill(today)
    var settling by rememberSaveable { mutableStateOf<Long?>(null) }
    Screen("Lessons to invoice", ::back) { padding ->
        ScrollBody(padding) {
            if (waiting.isEmpty()) EmptyState("All invoiced", "Lessons from your calendar appear here once they've happened, until an invoice covers them.")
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
        }
    }
    waiting.firstOrNull { it.client.id == settling }?.let {
        ConfirmDialog(
            "No invoice for ${if (it.lessons.size == 1) "this lesson" else "these ${it.count}"}?",
            "Choose this if they were free, or ${it.client.name} has already paid you another way. If you were paid, add it to Tips and other income on the Tax tab, so that it counts. Harpy won't ask about them again, and you can change your mind on each booking.",
            "No invoice needed", onConfirm = { settling = null; write { bookings().setNoCharge(it.lessons.map { lesson -> lesson.id }, true) } }, onDismiss = { settling = null },
        )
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

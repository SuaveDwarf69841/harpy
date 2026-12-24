package app.harpy.feature.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.harpy.data.Booking
import app.harpy.data.Settings
import app.harpy.domain.FinancialYear
import app.harpy.domain.asMoney
import app.harpy.domain.asRelativeDate
import app.harpy.domain.asTime
import app.harpy.domain.blockTime
import app.harpy.domain.timeBlock
import app.harpy.domain.unpaidInvoices
import app.harpy.domain.upcoming
import app.harpy.feature.backup.backupAttention
import app.harpy.feature.reminders.ReminderPermissionCard
import app.harpy.feature.reminders.Reminders
import app.harpy.ui.EmptyState
import app.harpy.ui.FactRow
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.strings

@Composable
fun HarpyScope.HomeScreen() = Screen(
    title = data.settings.businessName.ifBlank { "Harpy" },
    actions = {
        IconButton(onClick = { go(Routes.CLIENTS) }) { Icon(Icons.Outlined.People, "Clients") }
        IconButton(onClick = { go(Routes.SETTINGS) }) { Icon(Icons.Outlined.Settings, "Settings") }
    },
) { padding ->
    val upcoming = data.bookings.upcoming(today)
    ScrollBody(padding) {
        val next = upcoming.firstOrNull()
        if (next != null) {
            NextBooking(next)
        } else {
            EmptyState("No bookings coming up", "Add a wedding, event or lesson and it will show here.", "Add booking") { go(Routes.editBooking()) }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickAdd("Booking", Modifier.weight(1f)) { go(Routes.editBooking()) }
            QuickAdd("Invoice", Modifier.weight(1f)) { go(Routes.editInvoice()) }
            QuickAdd("Expense", Modifier.weight(1f)) { go(Routes.editExpense()) }
        }

        if (data.settings.remindersOn && upcoming.isNotEmpty()) {
            val context = LocalContext.current.applicationContext
            ReminderPermissionCard(onTurnOff = {
                write(then = { Reminders.sync(context, it) }) {
                    (settings().get() ?: Settings()).copy(remindersOn = false).also { settings().update(it) }
                }
            })
        }

        val attention = Reminders.attention(data, today) + listOfNotNull(backupAttention())
        if (attention.isNotEmpty() || data.settings.businessName.isBlank()) {
            SectionTitle("Needs attention")
            if (data.settings.businessName.isBlank()) {
                ListRow("Add your business details", detail = "Your name, ABN and bank details go on every invoice.", onClick = { go(Routes.SETTINGS) })
            }
            attention.forEach { item ->
                ListRow(
                    item.title, detail = item.detail, onClick = { go(item.route) },
                    string = if (item.urgent) MaterialTheme.colorScheme.error else MaterialTheme.strings.warning,
                )
            }
        }

        if (upcoming.size > 1) {
            SectionTitle("After that") { TextButton(onClick = { go(Routes.CALENDAR) }) { Text("Calendar") } }
            upcoming.drop(1).take(4).forEach { booking ->
                ListRow(
                    data.titleOf(booking), detail = booking.venue, trailing = booking.date.asRelativeDate(today), trailingDetail = booking.startMinute.asTime(),
                    string = MaterialTheme.strings.of(booking.type), onClick = { go(Routes.booking(booking.id)) },
                )
            }
        }

        val year = FinancialYear.of(today)
        SectionTitle("Money")
        Panel {
            FactRow("Received in ${year.label}", data.payments.filter { it.date in year }.sumOf { it.amountCents }.asMoney())
            FactRow("Still owed to you", data.unpaidInvoices(today).sumOf { it.owingCents }.asMoney())
        }
    }
}

@Composable
private fun QuickAdd(label: String, modifier: Modifier, onClick: () -> Unit) {
    FilledTonalButton(onClick, modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 8.dp)) { Text("+ $label", maxLines = 1) }
}

/** The one thing the harpist needs at a glance: what is next, and when to leave. */
@Composable
private fun HarpyScope.NextBooking(booking: Booking) {
    val block = booking.timeBlock()
    val ink = MaterialTheme.strings.onHero
    Card(
        Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.strings.hero, contentColor = ink),
    ) {
        Box(Modifier.clickable { go(Routes.booking(booking.id)) }.fillMaxWidth()) {
            HarpStrings(ink, Modifier.matchParentSize())
            Column(Modifier.padding(20.dp).fillMaxWidth(0.72f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(booking.date.asRelativeDate(today), style = MaterialTheme.typography.titleSmall)
                Text(data.titleOf(booking), style = MaterialTheme.typography.headlineMedium)
                if (booking.venue.isNotBlank()) Text(booking.venue, style = MaterialTheme.typography.bodyLarge)
                Text(
                    "Leave ${block.leave.blockTime()}", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleLarge,
                )
                Text("Play ${block.start.blockTime()} to ${block.end.blockTime()}", style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/** An octave and a bit of harp strings: C red, F blue, the rest gut. */
@Composable
private fun HarpStrings(gut: Color, modifier: Modifier) = Canvas(modifier) {
    val red = Color(0xFFFF8A7E)
    val blue = Color(0xFF7DB8FF)
    val count = 10
    val left = size.width * 0.74f
    val gap = (size.width - left) / count
    repeat(count) { i ->
        val x = left + gap * (i + 0.5f)
        val color = when (i % 7) { 1 -> red; 4 -> blue; else -> gut.copy(alpha = 0.32f) }
        // Longer towards the bass, like the real thing.
        drawLine(color, Offset(x, 0f), Offset(x, size.height * (0.98f - 0.065f * i)), strokeWidth = (2.6f - 0.15f * i).dp.toPx() * 0.8f)
    }
}

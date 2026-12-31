package app.harpy.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EditCalendar
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.RequestQuote
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.harpy.data.BookingStatus
import app.harpy.data.Settings
import app.harpy.domain.FinancialYear
import app.harpy.domain.asMoney
import app.harpy.domain.asRelativeDate
import app.harpy.domain.asTime
import app.harpy.domain.notOver
import app.harpy.domain.unpaidInvoices
import app.harpy.domain.upcoming
import app.harpy.feature.backup.backupAttention
import app.harpy.feature.email.EmailButton
import app.harpy.feature.email.emailAttention
import app.harpy.feature.gigs.GigsRow
import app.harpy.feature.harps.harpsSummary
import app.harpy.feature.homehours.HoursTimer
import app.harpy.feature.invoices.receivedByMonth
import app.harpy.feature.reminders.ReminderPermissionCard
import app.harpy.feature.reminders.Reminders
import app.harpy.feature.sync.syncAttention
import app.harpy.ui.Figure
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.Panel
import app.harpy.ui.QuickAction
import app.harpy.ui.QuickActions
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.strings
import java.time.LocalTime

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HarpyScope.HomeScreen() = Screen(
    title = data.settings.businessName.ifBlank { "Harpy" },
    cover = true,
    actions = {
        EmailButton()
        IconButton(onClick = { go(Routes.SEARCH) }) { Icon(Icons.Outlined.Search, "Search") }
        IconButton(onClick = { go(Routes.CLIENTS) }) { Icon(Icons.Outlined.People, "Clients") }
        IconButton(onClick = { go(Routes.SETTINGS) }) { Icon(Icons.Outlined.Settings, "Settings") }
    },
) { padding ->
    val upcoming = data.bookings.upcoming(today).notOver(today, LocalTime.now().toSecondOfDay() / 60)
    ScrollBody(padding, top = { Cover(upcoming) }) {
        QuickActions(
            listOf(
                QuickAction("New booking", Icons.Outlined.EditCalendar) { go(Routes.editBooking()) },
                QuickAction("New invoice", Icons.Outlined.RequestQuote) { go(Routes.editInvoice()) },
                QuickAction("New expense", Icons.Outlined.ReceiptLong) { go(Routes.editExpense()) },
            ),
            Modifier.padding(top = 12.dp),
        )

        val timer = LocalContext.current.applicationContext.let { remember { HoursTimer.running(it) } }
        if (timer != null) ListRow("Timing your work at home", detail = timer.startedText(today), onClick = { go(Routes.HOME_HOURS) })

        if ((data.settings.remindersOn || data.settings.leaveAlertMinutes > 0) && upcoming.isNotEmpty()) {
            val context = LocalContext.current.applicationContext
            ReminderPermissionCard(onTurnOff = {
                write(then = { Reminders.sync(context, it) }) {
                    (settings().get() ?: Settings()).copy(remindersOn = false, leaveAlertMinutes = 0).also { settings().update(it) }
                }
            })
        }

        val emails = emailAttention()
        val attention = listOfNotNull(syncAttention()) + Reminders.attention(data, today) + listOfNotNull(backupAttention())
        if (attention.isNotEmpty() || emails.isNotEmpty() || data.settings.businessName.isBlank()) {
            SectionTitle("Needs attention")
            if (data.settings.businessName.isBlank()) {
                ListRow("Add your business details", detail = "Your name, ABN and bank details go on every invoice.", onClick = { go(Routes.SETTINGS) })
            }
            emails.forEach { ListRow(it.title, detail = it.detail, string = MaterialTheme.colorScheme.error, onClick = { go(it.route) }) }
            attention.forEach { item ->
                ListRow(
                    item.title, detail = item.detail, onClick = { go(item.route) },
                    string = if (item.urgent) MaterialTheme.colorScheme.error else MaterialTheme.strings.warning,
                )
            }
        }

        if (upcoming.size > NAMED) {
            SectionTitle("After that") { TextButton(onClick = { go(Routes.CALENDAR) }) { Text("Calendar") } }
            upcoming.drop(NAMED).take(4).forEach { booking ->
                ListRow(
                    data.titleOf(booking), detail = booking.venue, trailing = booking.date.asRelativeDate(today), trailingDetail = booking.startMinute.asTime(),
                    string = MaterialTheme.strings.of(booking.type), open = booking.status == BookingStatus.ENQUIRY, onClick = { go(Routes.booking(booking.id)) },
                )
            }
        }

        SectionTitle("Projects")
        GigsRow()

        val year = FinancialYear.of(today)
        SectionTitle("Money")
        Panel(onClick = { go(Routes.MONEY) }) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Figure("Still owed to you", data.unpaidInvoices(today).sumOf { it.owingCents }.asMoney(), inButton = true)
                Figure("Received in ${year.label}", data.receivedByMonth(year).sumOf { it.cents }.asMoney(), inButton = true)
            }
        }

        val onlyHarp = data.harps().singleOrNull()
        ListRow(
            if (onlyHarp != null) "Your harp" else "Your harps", detail = data.harpsSummary(today),
            onClick = { go(if (onlyHarp != null) Routes.harp(onlyHarp.id) else Routes.HARPS) },
        )
    }
}

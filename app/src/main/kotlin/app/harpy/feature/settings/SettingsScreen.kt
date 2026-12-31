package app.harpy.feature.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import app.harpy.data.DocumentKind
import app.harpy.data.Settings
import app.harpy.feature.backup.backupSummary
import app.harpy.feature.email.emailSummary
import app.harpy.feature.gigs.gigLinksSummary
import app.harpy.feature.maps.mapsSummary
import app.harpy.feature.phonecalendar.calendarLinkSummary
import app.harpy.feature.reminders.LEAVE_ALERT_CHOICES
import app.harpy.feature.reminders.ReminderPermissionCard
import app.harpy.feature.reminders.Reminders
import app.harpy.feature.reminders.leaveAlertLabel
import app.harpy.feature.sync.syncSummary
import app.harpy.feature.widget.WidgetOffer
import app.harpy.ui.ChoiceField
import app.harpy.feature.lock.appLockSummary
import app.harpy.feature.undo.deletedSummary
import app.harpy.ui.Field
import app.harpy.ui.FieldPair
import app.harpy.ui.HarpyScope
import app.harpy.ui.IntField
import app.harpy.ui.ListRow
import app.harpy.ui.MoneyField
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

@Composable
fun HarpyScope.SettingsScreen() {
    val context = LocalContext.current.applicationContext
    val original by rememberDraft { data.settings }
    var draft by rememberDraft { data.settings }
    val abnError = abnProblem(draft.abn)

    val quoteProblem = if (draft.nextQuoteNumber == original.nextQuoteNumber) "" else data.numberProblem(DocumentKind.QUOTE, draft.nextQuoteNumber)
    val invoiceProblem = if (draft.nextInvoiceNumber == original.nextInvoiceNumber) "" else data.numberProblem(DocumentKind.INVOICE, draft.nextInvoiceNumber)
    val problem = invoiceProblem.ifEmpty { quoteProblem }
    var tried by rememberSaveable { mutableStateOf(false) }

    fun save() {
        tried = true
        if (problem.isNotEmpty()) return
        val edited = draft
        write(then = { saved: Settings -> Reminders.sync(context, saved); back() }) {
            // The next numbers move on by themselves, and the invoice email and Google Maps have screens of their own that open from this one.
            catchUp(original, edited, settings().get()).also { settings().update(it) }
        }
    }

    Screen("Settings", rememberDiscardGuard(draft != original, ::back), bottomBar = { SaveBar(problem = if (tried) problem else "") { save() } }) { padding ->
        ScrollBody(padding) {
            SectionTitle("Your business")
            Text("These details are printed on quotes and invoices.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Field("Business or trading name", draft.businessName, { draft = draft.copy(businessName = it) }, capitals = KeyboardCapitalization.Words)
            Field("ABN", draft.abn, { draft = draft.copy(abn = it) }, keyboard = KeyboardType.Number, error = abnError)
            Field("Phone", draft.phone, { draft = draft.copy(phone = it) }, keyboard = KeyboardType.Phone)
            Field("Email", draft.email, { draft = draft.copy(email = it) }, keyboard = KeyboardType.Email)
            Field("Address", draft.address, { draft = draft.copy(address = it) }, lines = 2, capitals = KeyboardCapitalization.Words)

            ListRow("Look of your paperwork", detail = "Logo, colour and layout for quotes, invoices and contracts", onClick = { go(Routes.BRANDING) })

            SectionTitle("Getting paid")
            Field("Payment details", draft.paymentDetails, { draft = draft.copy(paymentDetails = it) }, lines = 3, help = "Account name, BSB and account number")
            IntField("Payment due after", draft.paymentTermDays, { draft = draft.copy(paymentTermDays = it) }, range = 0..365, suffix = "days")
            MoneyField("Travel fee per km", draft.travelFeeCentsPerKm, { draft = draft.copy(travelFeeCentsPerKm = it) }, help = "Leave empty if you don't charge for travel")
            SwitchRow(
                "Registered for GST", draft.gstRegistered, { draft = draft.copy(gstRegistered = it) },
                help = "New invoices will show GST. Invoices you already have won't change.",
            )
            FieldPair(
                { NextNumber("Next invoice", DocumentKind.INVOICE, draft.nextInvoiceNumber, invoiceProblem, it) { next -> draft = draft.copy(nextInvoiceNumber = next) } },
                { NextNumber("Next quote", DocumentKind.QUOTE, draft.nextQuoteNumber, quoteProblem, it) { next -> draft = draft.copy(nextQuoteNumber = next) } },
            )
            ListRow("Invoice email", detail = "The message that goes with an invoice", onClick = { go(Routes.INVOICE_EMAIL) })
            ListRow("Packages and prices", detail = "What you offer on each harp, and your PA", onClick = { go(Routes.PACKAGES) })

            SectionTitle("New bookings start with")
            FieldPair(
                { IntField("Travel", draft.defaultTravelMinutes, { draft = draft.copy(defaultTravelMinutes = it) }, it, 0..1440, "min") },
                { IntField("Setup", draft.defaultSetupMinutes, { draft = draft.copy(defaultSetupMinutes = it) }, it, 0..1440, "min") },
            )
            ListRow("Google Maps", detail = data.mapsSummary(), onClick = { go(Routes.MAPS) })
            Field("Car", draft.defaultCar, { draft = draft.copy(defaultCar = it) }, help = "Used in the trip log, such as the make or number plate")
            Field("Packing checklist", draft.packingTemplate, { draft = draft.copy(packingTemplate = it) }, lines = 6, help = "One item per line")

            SectionTitle("On your computer")
            ListRow("Website and sync", detail = syncSummary(), onClick = { go(Routes.SYNC) })

            SectionTitle("Email")
            ListRow("Email in Harpy", detail = emailSummary(), onClick = { go(Routes.EMAIL_SETUP) })

            SectionTitle("Your gigs")
            ListRow("Humanitix and Instagram", detail = gigLinksSummary(), onClick = { go(Routes.GIG_LINKS) })

            SectionTitle("Phone calendar")
            ListRow("Google or Samsung calendar", detail = calendarLinkSummary(), onClick = { go(Routes.PHONE_CALENDAR) })

            SectionTitle("Reminders")
            SwitchRow("Daily reminder", draft.remindersOn, { draft = draft.copy(remindersOn = it) }, help = "Tomorrow's bookings, packing, unpaid balances and harp care")
            if (draft.remindersOn) TimeField("Remind me at", draft.reminderMinute, { draft = draft.copy(reminderMinute = it) })
            ChoiceField("Time to leave alert", draft.leaveAlertMinutes, LEAVE_ALERT_CHOICES, ::leaveAlertLabel, { draft = draft.copy(leaveAlertMinutes = it) })
            if (draft.remindersOn || draft.leaveAlertMinutes > 0) ReminderPermissionCard()
            ListRow("Follow-ups with clients", detail = "Messages before a wedding, after you've played, and when someone goes quiet", onClick = { go(Routes.FOLLOW_UPS) })
            WidgetOffer()

            SectionTitle("Keeping your records safe")
            ListRow("Backup and restore", detail = backupSummary(), onClick = { go(Routes.BACKUP) })
            ListRow("App lock", detail = appLockSummary(), onClick = { go(Routes.APP_LOCK) })
            ListRow("Recently deleted", detail = deletedSummary(data.deleted.size), onClick = { go(Routes.DELETED) })
        }
    }
}

/** For carrying on from the numbers someone used before they had Harpy. */
@Composable
private fun NextNumber(label: String, kind: DocumentKind, next: Int, problem: String, modifier: Modifier, onChange: (Int) -> Unit) =
    IntField(label, next, onChange, modifier, range = 1..999_999, help = "It will be ${kind.number(next)}", error = problem)

/** What to say under a field for an ABN, which can be left empty. */
fun abnProblem(text: String): String = if (text.isBlank() || isValidAbn(text)) "" else "Check this ABN. It should have 11 digits."

/** The ATO's check: take 1 from the first digit, weight every digit, and the sum divides by 89. */
fun isValidAbn(text: String): Boolean {
    val digits = text.filterNot { it.isWhitespace() }
    if (digits.length != 11 || digits.any { it !in '0'..'9' }) return false
    val weights = intArrayOf(10, 1, 3, 5, 7, 9, 11, 13, 15, 17, 19)
    return digits.mapIndexed { i, c -> ((c - '0') - if (i == 0) 1 else 0) * weights[i] }.sum() % 89 == 0
}

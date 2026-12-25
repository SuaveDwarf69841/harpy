package app.harpy.feature.welcome

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.harpy.data.HarpyData
import app.harpy.data.Settings
import app.harpy.feature.reminders.Reminders
import app.harpy.feature.settings.isValidAbn
import app.harpy.feature.sync.sync
import app.harpy.ui.Field
import app.harpy.ui.Harp
import app.harpy.ui.HarpyScope
import app.harpy.ui.IntField
import app.harpy.ui.LightStatusBarIcons
import app.harpy.ui.LimitTextSize
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SwitchRow
import app.harpy.ui.TimeField
import app.harpy.ui.rememberDraft
import app.harpy.ui.strings

/** Whether to greet someone. Never shown to a person who already has records, such as after an update or a restore. */
object Welcome {
    private const val SEEN = "seen"
    private fun store(context: Context) = context.getSharedPreferences("welcome", Context.MODE_PRIVATE)

    fun isNeeded(context: Context, data: HarpyData): Boolean = !store(context).getBoolean(SEEN, false) && data.isUnused

    fun done(context: Context) = store(context).edit().putBoolean(SEEN, true).apply()
}

private val HarpyData.isUnused: Boolean
    get() = settings.businessName.isBlank() &&
        listOf(clients, bookings, songs, packages, invoices, expenses, trips, equipment).all { it.isEmpty() }

private const val STEPS = 3

/** Three short pages that fill in what invoices and bookings need. Everything can be skipped and is also in Settings. */
@Composable
fun HarpyScope.WelcomeScreen() {
    val context = LocalContext.current.applicationContext
    var step by rememberSaveable { mutableIntStateOf(0) }
    val sync by sync().state.collectAsStateWithLifecycle()
    // Connected to the website since this was opened. These pages would write over the details that come from there.
    if (sync.on) {
        LaunchedEffect(Unit) { Welcome.done(context); closeAll() }
        return
    }
    val original by rememberDraft { data.settings }
    var draft by rememberDraft { data.settings }

    /** Keeps whatever was typed, even when the rest is skipped. */
    fun finish() {
        Welcome.done(context)
        if (draft == original) { back(); return }
        val typed = draft
        write(then = { saved: Settings -> Reminders.sync(context, saved); back() }) {
            settings().insertIfMissing(Settings())
            val now = settings().get() ?: Settings()
            now.copy(
                businessName = typed.businessName.trim(), abn = typed.abn.trim(), phone = typed.phone.trim(), email = typed.email.trim(),
                paymentDetails = typed.paymentDetails.trim(), gstRegistered = typed.gstRegistered,
                defaultTravelMinutes = typed.defaultTravelMinutes, defaultSetupMinutes = typed.defaultSetupMinutes,
                remindersOn = typed.remindersOn, reminderMinute = typed.reminderMinute,
            ).also { settings().update(it) }
        }
    }

    BackHandler { if (step > 0) step-- else finish() }
    when (step) {
        0 -> Greeting(onStart = { step = 1 }, onRestore = { go(Routes.RESTORE) }, onConnect = { go(Routes.SYNC) }, onSkip = ::finish)
        1 -> Page(step, "Your business", "Printed at the top of your quotes and invoices.", { step-- }, { step++ }, ::finish) {
            Field("Business or trading name", draft.businessName, { draft = draft.copy(businessName = it) }, capitals = KeyboardCapitalization.Words)
            Field(
                "ABN", draft.abn, { draft = draft.copy(abn = it) }, keyboard = KeyboardType.Number,
                error = if (draft.abn.isBlank() || isValidAbn(draft.abn)) "" else "Check this ABN. It should have 11 digits.",
            )
            Field("Phone", draft.phone, { draft = draft.copy(phone = it) }, keyboard = KeyboardType.Phone)
            Field("Email", draft.email, { draft = draft.copy(email = it) }, keyboard = KeyboardType.Email)
        }
        2 -> Page(step, "Getting paid", "Printed at the foot of every invoice, so clients know where to pay.", { step-- }, { step++ }, ::finish) {
            Field("Payment details", draft.paymentDetails, { draft = draft.copy(paymentDetails = it) }, lines = 3, help = "Account name, BSB and account number")
            SwitchRow(
                "Registered for GST", draft.gstRegistered, { draft = draft.copy(gstRegistered = it) },
                help = "Leave this off if you're not sure. Harpy tells you when your sales get close to the limit.",
            )
        }
        else -> Page(step, "Getting there", "Each new booking starts with these, so Harpy can tell you when to leave.", { step-- }, null, ::finish) {
            IntField("Usual travel time", draft.defaultTravelMinutes, { draft = draft.copy(defaultTravelMinutes = it) }, range = 0..1440, suffix = "min")
            IntField(
                "Time to set up and tune", draft.defaultSetupMinutes, { draft = draft.copy(defaultSetupMinutes = it) }, range = 0..1440, suffix = "min",
            )
            SwitchRow(
                "Daily reminder", draft.remindersOn, { draft = draft.copy(remindersOn = it) }, help = "Tomorrow's bookings, packing and unpaid invoices",
            )
            if (draft.remindersOn) TimeField("Remind me at", draft.reminderMinute, { draft = draft.copy(reminderMinute = it) })
        }
    }
}

@Composable
private fun Greeting(onStart: () -> Unit, onRestore: () -> Unit, onConnect: () -> Unit, onSkip: () -> Unit) {
    val strings = MaterialTheme.strings
    LightStatusBarIcons()
    BoxWithConstraints(Modifier.fillMaxSize().background(strings.hero).safeDrawingPadding(), contentAlignment = Alignment.Center) {
        // Small enough on a short phone that every way in can be seen without scrolling.
        val harp = (maxHeight - 490.dp).coerceIn(140.dp, 270.dp)
        Column(
            Modifier.widthIn(max = 480.dp).verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Harp(Modifier.height(harp))
            Text("Welcome to Harpy", Modifier.padding(top = 20.dp).semantics { heading() }, style = MaterialTheme.typography.displaySmall, color = strings.onHero, textAlign = TextAlign.Center)
            Text(
                "Bookings, music, money and tax records for a working harpist. Your records are kept on this phone, and Harpy works without a signal.",
                style = MaterialTheme.typography.bodyLarge, color = strings.onHeroQuiet, textAlign = TextAlign.Center,
            )
            Button(
                onStart, Modifier.padding(top = 12.dp).fillMaxWidth().heightIn(min = 52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = strings.onHero, contentColor = strings.hero),
            ) { Text("Set up in three steps") }
            for ((text, onClick) in listOf("Restore from a backup" to onRestore, "Connect to your Harpy website" to onConnect)) OutlinedButton(
                onClick, Modifier.fillMaxWidth().heightIn(min = 52.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = strings.onHero), border = BorderStroke(1.dp, strings.onHeroQuiet),
            ) { Text(text, textAlign = TextAlign.Center) }
            TextButton(onSkip, Modifier.heightIn(min = 48.dp), colors = ButtonDefaults.textButtonColors(contentColor = strings.onHero)) { Text("Skip for now") }
        }
    }
}

@Composable
private fun Page(step: Int, title: String, why: String, onBack: () -> Unit, onNext: (() -> Unit)?, onFinish: () -> Unit, fields: @Composable () -> Unit) =
    Screen(
        title, onBack,
        actions = { if (onNext != null) LimitTextSize(1.2f) { TextButton(onFinish) { Text("Finish later") } } },
        bottomBar = { SaveBar(if (onNext != null) "Continue" else "Finish", onNext ?: onFinish) },
    ) { padding ->
        ScrollBody(padding) {
            Progress(step)
            Text(why, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            fields()
        }
    }

@Composable
private fun Progress(step: Int) {
    val done = MaterialTheme.colorScheme.primary
    val ahead = MaterialTheme.colorScheme.outlineVariant
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(STEPS) { i -> Box(Modifier.weight(1f).height(3.dp).background(if (i < step) done else ahead, MaterialTheme.shapes.extraSmall)) }
        }
        Text("Step $step of $STEPS", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

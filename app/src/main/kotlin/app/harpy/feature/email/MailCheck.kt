package app.harpy.feature.email

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.harpy.HarpyApp
import app.harpy.data.HarpyData
import app.harpy.feature.reminders.Notice
import app.harpy.feature.reminders.Notifications
import app.harpy.ui.Routes
import java.util.concurrent.TimeUnit

/** Looks for new email while Harpy is closed, only when the harpist asked to be told about it. */
internal object MailCheck {
    const val NAME = "email-check"

    fun sync(context: Context, account: MailAccount?) {
        // Always ready on a phone. Unit tests of other screens start the app without it.
        if (!WorkManager.isInitialized()) return
        val work = WorkManager.getInstance(context)
        if (account == null || account.alerts == MailAlerts.NEVER) {
            work.cancelUniqueWork(NAME)
            return
        }
        val when_ = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build()
        work.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<MailCheckWorker>(30, TimeUnit.MINUTES).setConstraints(when_).build())
    }
}

class MailCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as HarpyApp
        val account = app.mail.ready().account ?: return Result.success()
        val new = app.mail.checkNow()
        val state = app.mail.state.value
        Notifications.postMail(app, app.db.load().emailNotices(new, state, account.alerts))
        return Result.success()
    }
}

/** What to say about [new] email: one notice for each conversation, newest first, and none for newsletters. */
internal fun HarpyData.emailNotices(new: List<MailMessage>, state: MailState, alerts: MailAlerts): List<Notice> {
    if (alerts == MailAlerts.NEVER) return emptyList()
    return state.conversations.filter { conversation -> new.any { it.id in conversation } }
        .filter { if (alerts == MailAlerts.CLIENTS) clientIn(it, state.own) != null else !it.bulk || clientIn(it, state.own) != null }
        .take(5).map { conversation ->
            val latest = conversation.emails.last { email -> !email.mine }
            Notice(nameAt(latest.writer, state.messages), listOf(conversation.subject, latest.preview).filter { it.isNotBlank() }, Routes.conversation(latest.id))
        }
}

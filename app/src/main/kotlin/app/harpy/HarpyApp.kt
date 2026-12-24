package app.harpy

import android.app.Application
import app.harpy.data.HarpyDb
import app.harpy.data.Settings
import app.harpy.feature.backup.Backups
import app.harpy.feature.email.KeystoreLock
import app.harpy.feature.email.Mailbox
import app.harpy.feature.phonecalendar.CalendarCopy
import app.harpy.feature.phonecalendar.newCalendarKey
import app.harpy.feature.reminders.Reminders
import app.harpy.platform.clearSharedFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

open class HarpyApp : Application() {
    val db: HarpyDb by lazy { HarpyDb.open(this) }
    val backups: Backups by lazy { Backups(this) }
    val calendarCopy: CalendarCopy by lazy { CalendarCopy(this) }
    val mail: Mailbox by lazy { makeMailbox() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    protected open fun makeMailbox() = Mailbox(this, KeystoreLock(), { db })

    override fun onCreate() {
        super.onCreate()
        scope.launch {
            clearSharedFiles()
            db.settings().insertIfMissing(Settings())
            db.settings().setCalendarKey(newCalendarKey())
            Reminders.sync(this@HarpyApp, db.settings().get() ?: Settings())
            backups.start()
            calendarCopy.start(scope)
            Reminders.watch(this@HarpyApp, db)
        }
        scope.launch { mail.start() }
    }
}

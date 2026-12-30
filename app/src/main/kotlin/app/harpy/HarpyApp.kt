package app.harpy

import android.app.Application
import app.harpy.data.HarpyDb
import app.harpy.data.Settings
import app.harpy.feature.backup.Backups
import app.harpy.feature.email.KeystoreLock
import app.harpy.feature.email.Mailbox
import app.harpy.feature.gigs.GigLinks
import app.harpy.feature.lock.AppLock
import app.harpy.feature.maps.GoogleMaps
import app.harpy.feature.phonecalendar.CalendarCopy
import app.harpy.feature.phonecalendar.newCalendarKey
import app.harpy.feature.reminders.Reminders
import app.harpy.feature.sync.Sync
import app.harpy.feature.undo.forgetDeleted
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
    val lock: AppLock by lazy { AppLock(this) }
    val sync: Sync by lazy { makeSync() }
    val gigLinks: GigLinks by lazy { makeGigLinks() }
    val maps: GoogleMaps by lazy { makeMaps() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    protected open fun makeMailbox() = Mailbox(this, KeystoreLock(), { db })
    protected open fun makeSync() = Sync(this, KeystoreLock())
    protected open fun makeGigLinks() = GigLinks(this, KeystoreLock(), { db })
    protected open fun makeMaps() = GoogleMaps()

    override fun onCreate() {
        super.onCreate()
        scope.launch {
            clearSharedFiles()
            db.forgetDeleted(this@HarpyApp)
            db.settings().insertIfMissing(Settings())
            db.settings().setCalendarKey(newCalendarKey())
            Reminders.sync(this@HarpyApp, db.settings().get() ?: Settings())
            backups.start()
            calendarCopy.start(scope)
            Reminders.watch(this@HarpyApp, db)
        }
        scope.launch { mail.start() }
        scope.launch { sync.start() }
        scope.launch { gigLinks.start() }
    }
}

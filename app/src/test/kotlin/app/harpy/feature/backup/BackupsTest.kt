package app.harpy.feature.backup

import android.app.AlarmManager
import android.appwidget.AppWidgetManager
import android.os.Looper
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import app.harpy.HarpyApp
import app.harpy.feature.gigs.withGigs
import app.harpy.R
import app.harpy.SampleData
import app.harpy.data.*
import app.harpy.feature.undo.deleting
import app.harpy.feature.undo.putBack
import app.harpy.feature.widget.NextUpWidget
import app.harpy.insert
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

/** Whole backups and restores on the real database, with the file kept by a stand-in for Google Drive. */
@RunWith(RobolectricTestRunner::class)
class BackupsTest {
    @get:Rule val folder = TemporaryFolder()
    private val app: HarpyApp = ApplicationProvider.getApplicationContext()
    private val backups get() = app.backups
    private val drive by lazy { OtherApp.start(folder.root) }
    private val uri by lazy { drive.uri("Harpy backup.harpybackup") }
    private val file get() = drive.file("Harpy backup.harpybackup")
    private val state get() = backups.state.value

    init { WorkManagerTestInitHelper.initializeTestWorkManager(app) }

    private fun attach(path: String, text: String) = File(app.filesDir, path).apply { parentFile!!.mkdirs(); writeText(text) }
    private fun files() = attachments(app.filesDir).associateWith { File(app.filesDir, it).readText() }
    private fun load(): HarpyData = runBlocking { app.db.load() }
    private fun Job.finish() = runBlocking { withTimeout(30_000) { join() } }
    private fun <T : RestoreStep> settled(type: Class<T>): T = runBlocking { withTimeout(30_000) { type.cast(backups.restore.first { it !is RestoreStep.Working })!! } }
    private fun failure() = settled(RestoreStep.Failed::class.java).text

    private fun fill() = runBlocking {
        app.db.insert(SampleData.create().withGigs(20_800))
        // The app may have put in blank settings by itself first.
        app.db.settings().update(SampleData.create().settings.copy(calendarKey = "a1b2c3d4"))
        app.db.expenses().save(app.db.load().expenses.first { it.id == 1L }.copy(receiptFile = "strings.jpg"))
        app.db.tax().run {
            save(OtherIncome(date = 20_800, payer = "Harbour View Hotel", amountCents = 6_500))
            saveHours(listOf(HomeHours(date = 20_800, minutes = 90)))
            save(KmRate(2027, 91))
            save(TaxYearDetails(2027, taxPaidCents = 150_000))
        }
        app.db.bank().add(listOf(BankLine(date = 20_800, description = "STRINGS DIRECT", amountCents = -18_450)))
        app.db.followUps().save(FollowUp(FollowUpKind.THANKS, 5))
        app.db.invoices().cover(4, listOf(3))
        app.db.bookings().save(TimeOff(firstDay = 20_810, lastDay = 20_820, title = "Summer holidays"))
        app.db.bookings().remember(UntoldChange(1, 20_800, 900, "Estate"))
        app.db.bookings().saveOwnTypes(listOf(OwnBookingType(name = "corporate event")))
        app.db.bookings().saveOwnGenres(listOf(OwnGenre(name = "Bossa nova")))
        app.db.music().addSheets(2, listOf(Sheet(songId = 2, file = "clair.pdf", pages = 4)))
        app.db.contracts().save(Contract(clientId = 1, bookingId = 1, date = 20_800, clauses = "Payment"))
        app.db.contracts().save(ContractWording(ContractKind.PERFORMANCE, "Payment"))
        val parking = Expense(date = 20_801, supplier = "City Parking", amountCents = 1_840, receiptFile = "parking.jpg")
        app.db.expenses().save(parking)
        app.db.deleting("Expense, City Parking", listOf("receipts/parking.jpg")) { expenses().delete(app.db.load().expenses.first { it.receiptFile == "parking.jpg" }) }
        attach("receipts/parking.jpg", "parking")
        attach("receipts/strings.jpg", "receipt")
        attach("sheets/clair.pdf", "music")
        attach("demos/demo-1.mp3", "a recording")
        attach("sheets/clair.pdf.0.3.marks", "slower here")
        attach("brand/logo.png", "logo")
        load()
    }

    /** Leaves the phone as if Harpy had just been installed. */
    private fun newPhone() = runBlocking {
        withContext(Dispatchers.IO) { app.db.clearAllTables() }
        app.filesDir.listFiles()!!.forEach { it.deleteRecursively() }
        app.db.settings().insertIfMissing(Settings())
    }

    @Test fun aNewPhoneGetsEverythingBack() {
        val before = fill()
        val files = files()
        backups.keepIn(uri, "Clair de Lune").finish()
        assertNull(state.problem)
        assertEquals("in Google Drive", state.place!!.where)
        assertFalse("Priya" in file.readText(Charsets.ISO_8859_1))
        val copy = file.copyTo(drive.file("copy.harpybackup"))
        newPhone()
        backups.keepIn(uri, "").finish()
        assertNull(state.key)
        val phone = shadowOf(AppWidgetManager.getInstance(app))
        val widget = phone.createWidget(NextUpWidget::class.java, R.layout.widget_loading)

        backups.openBackup(drive.uri(copy.name))
        assertFalse(settled(RestoreStep.AskPassword::class.java).wrong)
        backups.tryPassword("Claire de Lune")
        assertTrue(settled(RestoreStep.AskPassword::class.java).wrong)
        backups.tryPassword("Clair de Lune")
        val found = settled(RestoreStep.Compare::class.java)
        assertTrue(found.phoneIsEmpty)
        assertTrue(found.losesNothing)
        assertEquals(before.bookings.size, found.lines.single { it.label == "Bookings" }.there)
        assertEquals("nothing changes before the person says so", 0, load().recordCount())

        backups.restoreOpened()
        settled(RestoreStep.Done::class.java)
        assertEquals(before, load())
        assertEquals(files, files())
        assertNotNull("time to leave for the next booking", shadowOf(app.getSystemService(AlarmManager::class.java)).peekNextScheduledAlarm())
        assertTrue(
            "the widget shows it too",
            (1..200).any {
                Thread.sleep(20)
                shadowOf(Looper.getMainLooper()).idle()
                phone.getViewFor(widget).findViewById<TextView>(R.id.title)?.text.toString() == "Wedding, Priya Nair"
            },
        )
    }

    /** Fails when a new table isn't in [fill], so that these tests always cover everything. */
    @Test fun whatWasDeletedCanStillBePutBackOnANewPhone() = runBlocking<Unit> {
        fill()
        val empty = app.db.openHelper.writableDatabase.countRows().filterValues { it == 0 }.keys
        assertEquals("put something in every table", emptySet<String>(), empty)
        backups.keepIn(uri, "").finish()
        newPhone()
        backups.openBackup(uri)
        settled(RestoreStep.Compare::class.java)
        backups.restoreOpened()
        settled(RestoreStep.Done::class.java)
        val gone = load().deleted.single()
        app.db.putBack(gone)
        assertEquals("parking.jpg", load().expenses.first { it.supplier == "City Parking" }.receiptFile)
        assertEquals("parking", files()["receipts/parking.jpg"])
    }

    @Test fun withoutAPasswordItIsAPlainZip() {
        fill()
        backups.keepIn(uri, "").finish()
        assertEquals("PK", file.readText(Charsets.ISO_8859_1).take(2))
        // To copy into src/test/resources/backups when this database version ships.
        file.copyTo(File("build/backups/version-${app.db.openHelper.readableDatabase.version}.harpybackup"), overwrite = true)
        assertEquals(file.length(), state.bytes)
        backups.openBackup(uri)
        assertTrue(settled(RestoreStep.Compare::class.java).losesNothing)
    }

    @Test fun newerRecordsAreShownThenKeptForUndo() {
        val old = fill()
        val oldFiles = files()
        backups.keepIn(uri, "").finish()
        runBlocking {
            app.db.clients().save(Client(name = "Added later"))
            app.db.bookings().save(load().booking(1)!!.copy(venue = "New venue"))
            app.db.expenses().delete(load().expenses.first { it.id == 3L })
        }
        attach("receipts/later.jpg", "later")
        attach("sheets/clair.pdf.0.3.marks", "pencilled on another phone")
        File(app.filesDir, "receipts/strings.jpg").delete()
        val newer = load()
        val newerFiles = files()

        backups.openBackup(uri)
        val found = settled(RestoreStep.Compare::class.java)
        assertFalse(found.losesNothing)
        assertEquals(mapOf("Bookings" to 1, "Clients" to 1), found.onlyHere.associate { it.label to it.onlyHere })
        assertEquals(2, found.filesOnlyHere)
        backups.restoreOpened()
        assertTrue(settled(RestoreStep.Done::class.java).canUndo)
        assertEquals(old, load())
        assertEquals(oldFiles, files())

        backups.undoRestore()
        settled(RestoreStep.Done::class.java)
        assertEquals(newer, load())
        assertEquals(newerFiles, files())
        // And back again.
        backups.undoRestore()
        settled(RestoreStep.Done::class.java)
        assertEquals(old, load())
        assertEquals(oldFiles, files())
    }

    /** Whoever has the key can run up a bill with it, and a backup may be passed around. */
    @Test fun theKeyToGoogleMapsStaysOnThePhone() = runBlocking {
        val key = "Key-that-works_123"
        fun bytes() = File(folder.root, "unpacked").let { to ->
            to.deleteRecursively()
            to.mkdirs()
            file.inputStream().use { readArchive(it, Unpacked(to)) }
            Unpacked(to).database.readText(Charsets.ISO_8859_1)
        }
        fill()
        app.db.settings().setMapsKey(key)
        app.db.settings().setStartAddress("The Studio, 9 Example Lane")
        val before = load()
        backups.keepIn(uri, "").finish()
        assertFalse(key in bytes())
        assertTrue("the rest of the row is there", "The Studio, 9 Example Lane" in bytes())
        assertEquals("the phone keeps it", before, load())
        assertEquals("nothing has changed since", 1, drive.writes.also { backups.save(onlyIfChanged = true) })
        assertEquals(1, drive.writes)

        backups.openBackup(uri)
        assertTrue("the key is no difference", settled(RestoreStep.Compare::class.java).losesNothing)
        backups.restoreOpened()
        settled(RestoreStep.Done::class.java)
        assertEquals(key, load().settings.mapsKey)

        // Taken off, the old one isn't left in the file either.
        app.db.settings().setMapsKey("")
        backups.saveNow().finish()
        assertFalse(key in bytes())

        // A key that was added since is kept when the restore is undone.
        app.db.settings().setMapsKey("Another-key_456")
        backups.undoRestore()
        settled(RestoreStep.Done::class.java)
        assertEquals(key, load().settings.mapsKey)
        backups.undoRestore()
        settled(RestoreStep.Done::class.java)
        assertEquals("Another-key_456", load().settings.mapsKey)

        newPhone()
        backups.openBackup(uri)
        settled(RestoreStep.Compare::class.java)
        backups.restoreOpened()
        settled(RestoreStep.Done::class.java)
        assertEquals("a new phone starts without", "" to "The Studio, 9 Example Lane", load().settings.let { it.mapsKey to it.startAddress })
    }

    @Test fun idsAreNeverUsedTwiceAfterARestore() = runBlocking {
        fill()
        val gone = app.db.clients().save(Client(name = "Deleted before the backup"))
        app.db.clients().delete(load().client(gone)!!)
        backups.keepIn(uri, "").finish()
        newPhone()
        backups.openBackup(uri)
        settled(RestoreStep.Compare::class.java)
        backups.restoreOpened()
        settled(RestoreStep.Done::class.java)
        assertEquals(gone + 1, app.db.clients().save(Client(name = "Next")))
    }

    @Test fun nothingChangesWhenTheRecordsCannotBeSwapped() {
        fill()
        backups.keepIn(uri, "").finish()
        attach("sheets/clair.pdf", "newer music")
        runBlocking { app.db.clients().save(Client(name = "Added later")) }
        val before = load()
        val files = files()
        backups.openBackup(uri)
        settled(RestoreStep.Compare::class.java)
        // As if the phone's storage went wrong between looking and restoring.
        File(app.noBackupFilesDir, "restore/harpy.db").writeText("rubbish that is not a database at all")
        backups.restoreOpened()
        failure()
        assertEquals(before, load())
        assertEquals(files, files())
    }

    @Test fun damagedAndUnrelatedFilesAreRefused() {
        fill()
        backups.keepIn(uri, "").finish()
        val before = load()
        fun open(name: String, bytes: ByteArray): String { drive.file(name).writeBytes(bytes); backups.openBackup(drive.uri(name)); return failure() }
        assertEquals(ReadProblem.DAMAGED.text, open("cut", file.readBytes().let { it.copyOf(it.size / 2) }))
        assertEquals(ReadProblem.NOT_A_BACKUP.text, open("photo.jpg", byteArrayOf(-1, -40, -1, -32, 0, 16)))
        assertEquals(ReadProblem.NOT_A_BACKUP.text, open("empty", ByteArray(0)))
        backups.openBackup(drive.uri("missing"))
        assertEquals(ReadProblem.CANT_READ.text, failure())
        assertEquals(before, load())
    }

    @Test fun aBackupFromANewerHarpyIsRefused() {
        val later = drive.file("later")
        val database = File(folder.root, "x.db").apply { writeText("anything") }
        writeArchive(later.outputStream(), BackupInfo(schema = 99, madeAt = 1), database, app.filesDir, emptyList())
        backups.openBackup(drive.uri("later"))
        assertEquals(ReadProblem.TOO_NEW.text, failure())
    }

    @Test fun nightlyBackupWaitsForAChange() = runBlocking {
        fill()
        backups.keepIn(uri, "").finish()
        val first = state
        assertEquals(1, drive.writes)
        assertNull(backups.save(onlyIfChanged = true))
        assertEquals(1, drive.writes)
        assertEquals(first.savedAt, state.savedAt)
        assertTrue(state.matchedAt >= first.matchedAt)
        attach("receipts/new.jpg", "new")
        backups.save(onlyIfChanged = true)
        app.db.clients().save(Client(name = "New"))
        backups.save(onlyIfChanged = true)
        assertEquals(3, drive.writes)
    }

    @Test fun aGoodBackupIsNotReplacedByAnAlmostEmptyOne() {
        fill()
        backups.keepIn(uri, "").finish()
        val good = file.readBytes()
        newPhone()
        backups.saveNow().finish()
        assertEquals(SaveProblem.FAR_FEWER, state.problem)
        assertArrayEquals(good, file.readBytes())
        backups.saveNow(replaceAnyway = true).finish()
        assertNull(state.problem)
        assertFalse(good.contentEquals(file.readBytes()))
    }

    @Test fun takingOffAStatementIsNotTakenForLostRecords() = runBlocking {
        repeat(30) { app.db.clients().save(Client(name = "Client $it")) }
        app.db.bank().add((1L..300).map { BankLine(date = 20_000 + it, description = "Shop $it", amountCents = -100 * it) })
        backups.keepIn(uri, "").finish()
        app.db.bank().remove(0, 30_000)
        assertNull(backups.save(onlyIfChanged = true))
        assertNull(state.problem)
        app.db.load().clients.drop(5).forEach { app.db.clients().delete(it) }
        assertEquals(SaveProblem.FAR_FEWER, backups.save(onlyIfChanged = true))
    }

    @Test fun aFailedBackupSaysSoAndKeepsTheLastDate() {
        fill()
        backups.keepIn(uri, "").finish()
        val good = state
        drive.offline = true
        attach("receipts/new.jpg", "new")
        val worker = TestListenableWorkerBuilder<BackupWorker>(app).build()
        assertEquals(ListenableWorker.Result.retry(), runBlocking { worker.doWork() })
        assertEquals(SaveProblem.CANT_OPEN, state.problem)
        assertEquals(good.savedAt, state.savedAt)
        drive.offline = false
        assertEquals(ListenableWorker.Result.success(), runBlocking { worker.doWork() })
        assertNull(state.problem)
        assertNotEquals(good.fingerprint, state.fingerprint)
        assertFalse("nothing is left lying around", File(app.cacheDir, "backup").exists())
    }

    @Test fun anAppThatCannotClearTheOldFileStillGetsAGoodBackup() {
        fill()
        drive.canClearFirst = false
        for (password in listOf("", "Clair de Lune")) {
            attach("sheets/big.pdf", "music ".repeat(20) + kotlin.random.Random(1).nextBytes(90_000).joinToString(""))
            backups.keepIn(uri, password).finish()
            File(app.filesDir, "sheets/big.pdf").delete()
            backups.saveNow().finish()
            assertNull(state.problem)
            assertTrue("the old end is still there", file.length() > state.bytes)
            backups.openBackup(uri)
            assertTrue(settled(RestoreStep.Compare::class.java).losesNothing)
        }
    }

    @Test fun settingsSurviveARestart() {
        fill()
        backups.keepIn(uri, "Clair de Lune").finish()
        backups.setNightly(false).finish()
        val again = Backups(app)
        assertEquals(state.place, again.state.value.place)
        assertArrayEquals(state.key!!.secret, again.state.value.key!!.secret)
        assertFalse(again.state.value.nightly)
        assertTrue(app.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission })
    }

    @Test fun continuesInTheSameFileOnTheNewPhone() {
        fill()
        backups.keepIn(uri, "Clair de Lune").finish()
        newPhone()
        app.getSharedPreferences("backup", 0).edit().clear().commit()
        val phone = Backups(app)
        fun <T : RestoreStep> settled(type: Class<T>): T = runBlocking { withTimeout(30_000) { type.cast(phone.restore.first { it !is RestoreStep.Working })!! } }
        phone.openBackup(uri)
        settled(RestoreStep.AskPassword::class.java)
        phone.tryPassword("Clair de Lune")
        settled(RestoreStep.Compare::class.java)
        phone.restoreOpened()
        assertTrue(settled(RestoreStep.Done::class.java).run { canContinueThere && !canUndo })
        assertTrue(phone.mayWriteToSource())
        phone.continueThere().finish()
        assertEquals(uri.toString(), phone.state.value.place!!.uri)
        assertTrue(phone.state.value.key != null && phone.state.value.savedAt > 0)
    }

    /**
     * Every backup a released Harpy could have made must still restore. The files in
     * src/test/resources/backups were made by that version's own code.
     */
    @Test fun backupsFromEveryReleasedVersionRestore() {
        val old = File("src/test/resources/backups").listFiles()!!.sortedBy { it.name }
        assertTrue(old.isNotEmpty())
        old.forEach { made ->
            made.copyTo(drive.file(made.name))
            backups.openBackup(drive.uri(made.name))
            assertTrue(made.name, settled(RestoreStep.Compare::class.java).info.schema <= app.db.openHelper.writableDatabase.version)
            backups.restoreOpened()
            settled(RestoreStep.Done::class.java)
            val data = load()
            assertEquals(made.name, "Willow Harp", data.settings.businessName)
            // The sample has had gigs, each with a booking of its own, since version 8.
            val gigs = if (made.name.filter(Char::isDigit).toInt() < 8) 0 else 3
            assertEquals(made.name, gigs, data.gigs.count { data.booking(it.bookingId) != null })
            assertEquals(made.name, listOf(3, 5 + gigs, 5, 4, 2), listOf(data.clients.size, data.bookings.size, data.invoices.size, data.songs.size, data.payments.size))
            assertEquals(made.name, listOf(215L to null), data.trips.map { it.kmTenths to it.returnTrip })
            assertEquals(made.name, "receipt", files()[data.expenses.first { it.receiptFile != null }.let { "receipts/${it.receiptFile}" }])
        }
    }

    @Test fun nightlyScheduleFollowsTheSwitchAndThePlace() {
        fun waiting() = WorkManager.getInstance(app).getWorkInfosForUniqueWork(BackupSchedule.NAME).get().filter { it.state == WorkInfo.State.ENQUEUED }
        assertTrue(waiting().isEmpty())
        backups.keepIn(uri, "").finish()
        assertEquals(NetworkType.UNMETERED, waiting().single().constraints.requiredNetworkType)
        backups.setNightly(false).finish()
        assertTrue(waiting().isEmpty())
        backups.setNightly(true).finish()
        val before = waiting().single().id
        runBlocking { backups.start() }
        assertEquals("starting the app doesn't push it back", before, waiting().single().id)
    }

    @Test fun runsAtTwoInTheMorning() {
        val perth = ZoneId.of("Australia/Perth")
        assertEquals(60, BackupSchedule.untilNight(ZonedDateTime.of(2026, 12, 24, 1, 0, 0, 0, perth)).toMinutes())
        assertEquals(24 * 60, BackupSchedule.untilNight(ZonedDateTime.of(2026, 12, 24, 2, 0, 0, 0, perth)).toMinutes())
    }
}

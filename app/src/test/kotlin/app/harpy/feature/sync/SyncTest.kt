package app.harpy.feature.sync

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import app.harpy.TestHarpyApp
import app.harpy.data.*
import app.harpy.domain.FinancialYear
import app.harpy.feature.backup.RestoreStep
import app.harpy.feature.bookings.adding
import app.harpy.feature.bookings.changeOwnGenres
import app.harpy.feature.bookings.changeOwnTypes
import app.harpy.feature.bookings.renaming
import app.harpy.feature.email.FakeProvider
import app.harpy.feature.invoices.HARPS
import app.harpy.feature.invoices.byHarp
import app.harpy.feature.invoices.priceOn
import app.harpy.feature.music.ShadowPdfRenderer
import app.harpy.feature.tax.detailsFor
import app.harpy.feature.undo.alreadyBack
import app.harpy.feature.undo.deleting
import app.harpy.feature.undo.putBack
import app.harpy.insert
import app.harpy.ui.dataForEveryScreen
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The phone's real database and sync, with a website that exists only in memory. */
@RunWith(RobolectricTestRunner::class)
class SyncTest {
    private val app: TestHarpyApp = ApplicationProvider.getApplicationContext()
    private val website = app.website.setUp()
    private val sync get() = app.sync
    private val state get() = sync.state.value
    private val live get() = app.db.openHelper.writableDatabase
    private val shape by lazy { live.shape() }
    private val browser by lazy { FakeBrowser(website, shape) }
    private val year = FinancialYear.of(java.time.LocalDate.now().toEpochDay())

    private fun load(): HarpyData = runBlocking { app.db.load() }
    private fun <T> phone(work: suspend HarpyDb.() -> T): T = runBlocking { app.db.work() }
    private fun fill() = phone { insert(dataForEveryScreen()) }
    private fun connect(): SyncTrouble? = runBlocking { sync.state.first { it.ready }; sync.connect(website.host, website.code).also { sync.now().join() } }
    /** Something here has changed, as the watcher would notice a moment later. */
    private fun round() = runBlocking { withTimeout(30_000) { sync.markChanged(); sync.now().join() } }
    private fun both() { round(); assertTrue(browser.sync()); round() }
    private fun answer(keep: Keep) = runBlocking { withTimeout(30_000) { sync.answer(keep).join() } }

    /** Whether the phone, the server and the browser all hold the same, down to the last column. */
    private fun assertAllAgree() {
        val here = SyncStore(app).use { live.read(shape, it.records(), it.runs(), idFor = website.keys::idFor) }.local
        val there = website.records()
        assertEquals(there.keys, here.keys)
        val merge = Merge(shape)
        for ((id, record) in there) assertTrue("$record\n${here[id]}", merge.same(record, here.getValue(id)))
        assertEquals(there.keys, browser.local.keys)
        for ((id, record) in there) assertTrue(merge.same(record, browser.local.getValue(id)))
        assertEquals(0, live.query("PRAGMA foreign_key_check").use { it.count })
    }

    private fun client(name: String, more: Map<String, JsonPrimitive> = emptyMap()) = Record("clients", mapOf("name" to JsonPrimitive(name)) + more)
    private fun booking(title: String, client: String?, run: String? = null) = Record(
        "bookings", mapOf("title" to JsonPrimitive(title), "type" to JsonPrimitive("WEDDING"), "status" to JsonPrimitive("CONFIRMED"), "clientId" to JsonPrimitive(client), "date" to JsonPrimitive(20_900), "seriesId" to JsonPrimitive(run)),
    )

    @Test fun nothingLeavesThePhoneUntilItIsConnected() {
        fill()
        round()
        assertFalse(state.on)
        assertEquals(emptyList<String>(), website.asked)
    }

    @Test fun connectingSendsEveryKindOfRecord() {
        fill()
        phone { followUps().save(FollowUp(FollowUpKind.THANKS, 1)); followUps().save(FollowUp(FollowUpKind.QUOTE, 1)); tax().save(KmRate(2027, 91)); tax().save(TaxYearDetails(2027)) }
        phone { contracts().save(ContractWording(ContractKind.LESSONS, "Be on time")); invoices().cover(1, listOf(load().bookings.first().id)); music().addSheets(1, listOf(Sheet(songId = 1, file = "sheet-a.jpg", pages = 1))) }
        assertNull(connect())
        assertNull(state.trouble)
        assertNull(state.question)
        val there = website.records().values.groupBy { it.t }
        assertEquals(shape.tables.keys, there.keys)
        shape.tables.keys.forEach { table -> assertEquals(table, live.query("SELECT count(*) FROM `$table`").use { it.moveToFirst(); it.getInt(0) }, there.getValue(table).size) }
        // A number only means something on this phone.
        assertTrue(there.values.flatten().none { record -> shape.tables.getValue(record.t).key == null && "id" in record.r })
        assertTrue(there.getValue("bookings").mapNotNull { it["clientId"] }.all { it in website.records() })
        assertTrue(browser.sync())
        assertAllAgree()

        // Once everybody agrees nothing more is sent.
        val seq = website.business.seq
        repeat(3) { round() }
        assertEquals(seq, website.business.seq)
    }

    @Test fun theCodeIsKeptLockedAndHasToBeRight() = runBlocking {
        sync.state.first { it.ready }
        assertEquals(SyncTrouble.CODE, sync.connect(website.host, "A".repeat(24)))
        assertEquals(SyncTrouble.OFFLINE, sync.connect("other.example.com", website.code))
        assertFalse(state.on)
        assertEquals(1, website.businesses.size)
        assertNull(connect())
        assertTrue(state.on)
        assertEquals(showCode(website.code), sync.code)
        assertFalse(website.code in File(syncFolder(app), "login").readText())
        // It is still connected after Harpy was closed.
        val later = Sync(app, FakeProvider.Backwards, website).also { it.start() }
        assertEquals(website.host, later.state.value.host)
    }

    @Test fun whatIsAddedOnTheWebsiteFindsItsPlace() {
        fill()
        connect()
        browser.sync()
        val before = load()
        val mia = browser.put(client("Mia Hart"))
        val run = newId()
        val rehearsal = browser.put(booking("Rehearsal", mia, run))
        val concert = browser.put(booking("Concert", mia, run))
        val alone = browser.put(booking("Party", null))
        val song = browser.find("songs").first().first
        browser.put(Record("set_list_items", mapOf("bookingId" to JsonPrimitive(concert), "songId" to JsonPrimitive(song), "title" to JsonPrimitive("Opening"))))
        browser.put(Record("follow_ups", mapOf("kind" to JsonPrimitive("THANKS"), "recordId" to JsonPrimitive(rehearsal))), website.keys.idFor("follow_ups|THANKS|$rehearsal"))
        browser.sync()
        round()
        val data = load()
        assertEquals(before.clients.size + 1, data.clients.size)
        val client = data.clients.single { it.name == "Mia Hart" }
        val (a, b) = data.bookings.filter { it.clientId == client.id }.sortedBy { it.id }
        assertEquals(listOf("Rehearsal", "Concert"), listOf(a.title, b.title))
        assertEquals(a.id, a.seriesId)
        assertEquals(a.id, b.seriesId)
        assertNull(data.bookings.single { it.title == "Party" }.seriesId)
        assertEquals(b.id, data.setListItems.single { it.title == "Opening" }.bookingId)
        assertEquals(data.songs.map { it.id }.toSet() + data.setListItems.mapNotNull { it.songId }, data.songs.map { it.id }.toSet())
        assertTrue(data.followUps.any { it.kind == FollowUpKind.THANKS && it.recordId == a.id })
        // The numbers it has here never leave, and a second look changes nothing.
        both()
        assertAllAgree()
        assertNotNull(browser.local[alone])
    }

    @Test fun editsOnBothSidesAreAllKept() {
        fill()
        connect()
        browser.sync()
        val (id, was) = browser.find("clients").first { it.second["name"] == load().clients.first().name }
        website.drops = { _, _ -> true }
        phone { clients().save(load().clients.first().copy(phone = "0400 999 999")) }
        round()
        assertEquals(SyncTrouble.OFFLINE, state.trouble)
        website.drops = { _, _ -> false }
        browser.edit(id, "notes", "Likes Satie")
        browser.sync()
        both()
        val now = load().clients.first { it.name == was["name"] }
        assertEquals("0400 999 999", now.phone)
        assertEquals("Likes Satie", now.notes)
        assertNull(state.trouble)
        assertAllAgree()
    }

    /** Added on the phone and on the website before either knew, it is there twice. */
    @Test fun aGigTypeAddedInBothPlacesShowsOnce() {
        fun here() = load().ownBookingTypes
        fun there() = browser.find("own_booking_types").map { it.second["name"] }
        fill()
        connect()
        browser.sync()
        phone { changeOwnTypes { adding("vow renewal") } }
        browser.put(Record("own_booking_types", mapOf("name" to JsonPrimitive("Vow renewal"), "position" to JsonPrimitive(2))))
        browser.sync()
        both()
        assertEquals(4, here().size)
        assertEquals(listOf("Corporate event", "Aged care concert", "Vow renewal"), here().typeChoices().filter { it.isOwn }.map { it.name })
        assertAllAgree()
        // Its new name is for both of them.
        phone { changeOwnTypes { renaming("vow renewal", "renewal of vows") } }
        both()
        assertEquals(2, there().count { it == "renewal of vows" })
        assertTrue(browser.remove(browser.find("own_booking_types").first { it.second["name"] == "aged care concert" }.first))
        browser.sync()
        round()
        assertEquals(listOf("Corporate event", "Renewal of vows"), here().typeChoices().filter { it.isOwn }.map { it.name })
        assertEquals("a booking of it is still one", "aged care concert", load().booking(31)!!.otherType)
        assertEquals("Gig type, Aged care concert, on the website", load().deleted.first { "on the website" in it.title }.title)
        assertAllAgree()
    }

    /** It says nothing about where the rest of the records came from. */
    @Test fun aGigTypeInBothPlacesAsksNothingOnConnecting() {
        fill()
        browser.put(Record("own_booking_types", mapOf("name" to JsonPrimitive("corporate event"))))
        browser.sync()
        assertNull(connect())
        assertNull(state.question)
        browser.sync()
        assertEquals(listOf("Corporate event", "Aged care concert"), load().ownBookingTypes.typeChoices().filter { it.isOwn }.map { it.name })
        assertAllAgree()
    }

    @Test fun aGenreAddedInBothPlacesShowsOnce() {
        fun own() = load().ownGenres.genreChoices() - GENRES.toSet()
        fill()
        browser.put(Record("own_genres", mapOf("name" to JsonPrimitive("Bossa nova"))))
        browser.sync()
        assertNull("sharing only a genre isn't having the same records", connect())
        assertNull(state.question)
        browser.sync()
        assertEquals(listOf("Bossa nova", "Musicals"), own())
        assertEquals("the booking takes its genres along", 1, browser.find("bookings").count { it.second["genres"] == "Classical\nBossa nova" })
        phone { changeOwnGenres { renaming("bossa nova", "Latin") } }
        both()
        assertEquals(2, browser.find("own_genres").count { it.second["name"] == "Latin" })
        assertTrue(browser.remove(browser.find("own_genres").first { it.second["name"] == "Musicals" }.first))
        browser.sync()
        round()
        assertEquals(listOf("Latin"), own())
        assertEquals("Classical\nBossa nova", load().booking(1)!!.genres)
        assertEquals("Genre, Musicals, on the website", load().deleted.first { "on the website" in it.title }.title)
        assertAllAgree()
    }

    @Test fun somethingDeletedOnTheWebsiteCanBePutBack() {
        fill()
        connect()
        browser.sync()
        val before = load()
        val booking = before.bookings.first { b -> before.setListItems.any { it.bookingId == b.id } }
        val (id, _) = browser.find("bookings").first { it.second["title"] == booking.title && it.second["date"] == "${booking.date}" }
        assertTrue(browser.remove(id))
        browser.sync()
        round()
        assertTrue(load().bookings.none { it.id == booking.id })
        assertTrue(load().setListItems.none { it.bookingId == booking.id })
        val gone = load().deleted.first { "on the website" in it.title }
        assertTrue(gone.title, gone.title.startsWith(before.titleOf(booking)))
        phone { putBack(gone) }
        assertEquals(before.bookings.first { it.id == booking.id }, load().bookings.first { it.id == booking.id })
        assertEquals(before.setListItems.count { it.bookingId == booking.id }, load().setListItems.count { it.bookingId == booking.id })
        // It goes back to the website as well.
        both()
        assertTrue(browser.find("bookings").any { it.second["title"] == booking.title && it.second["date"] == "${booking.date}" })
        assertAllAgree()
    }

    /** A booking with a set list, and its name on the website. */
    private fun bookingWithSongs(): Pair<Booking, String> {
        val booking = load().run { bookings.first { b -> setListItems.any { it.bookingId == b.id } } }
        return booking to browser.find("bookings").first { it.second["title"] == booking.title && it.second["date"] == "${booking.date}" }.first
    }

    @Test fun somethingDeletedHereAndChangedOnTheWebsiteIsNotPutBackTwice() {
        fill()
        connect()
        browser.sync()
        val (before, all) = bookingWithSongs() to load()
        val (booking, id) = before
        val gone = phone { deleting("Booking") { bookings().delete(booking) } }!!
        browser.edit(id, "notes", "Use the back door")
        browser.sync()
        round()
        // It is back as it was, under the same number, so there is nothing to put back.
        assertEquals(booking.copy(notes = "Use the back door"), load().bookings.first { it.id == booking.id })
        assertEquals(all.setListItems.toSet(), load().setListItems.toSet())
        assertEquals(emptyList<DeletedRecord>(), load().deleted)
        phone { putBack(gone) }
        assertEquals(all.bookings.size, load().bookings.size)
        assertEquals("Use the back door", load().booking(booking.id)!!.notes)
        both()
        assertAllAgree()
    }

    @Test fun aDeletionTakenBackOnTheWebsiteIsNotPutBackTwice() {
        fill()
        connect()
        browser.sync()
        val all = load()
        val (booking, id) = bookingWithSongs()
        val before = browser.local
        assertTrue(browser.remove(id))
        both()
        val gone = load().deleted.single()
        assertEquals(all.bookings.size - 1, load().bookings.size)
        (before - browser.local.keys).forEach { (other, record) -> browser.put(record, other) }
        browser.put(before.getValue(id), id)
        both()
        assertEquals(all.bookings.toSet(), load().bookings.toSet())
        assertEquals(all.setListItems.toSet(), load().setListItems.toSet())
        assertEquals(emptyList<DeletedRecord>(), load().deleted)
        phone { putBack(gone) }
        assertEquals(all.bookings.size, load().bookings.size)
        assertEquals(booking, load().booking(booking.id))
        both()
        assertAllAgree()
    }

    @Test fun somethingPutBackIsStillTheSameRecordEverywhere() {
        fill()
        connect()
        browser.sync()
        val all = load()
        val (booking, id) = bookingWithSongs()
        val away = FakeBrowser(website, shape).also { it.sync() }
        val gone = phone { deleting("Booking") { bookings().delete(booking) } }!!
        both()
        assertTrue(id !in browser.local)
        phone { putBack(gone) }
        both()
        assertTrue(id in browser.local)
        // A computer that was off all along, and had a change of its own to send.
        away.edit(id, "dressCode", "Long black")
        away.sync()
        both()
        assertEquals(all.bookings.size, load().bookings.size)
        assertEquals("Long black", load().booking(booking.id)!!.dressCode)
        assertAllAgree()
    }

    /** What came back is left alone, and the rest still can be. */
    @Test fun halfOfADeletionCanBePutBack() {
        fill()
        val student = load().run { students.first { s -> lessonNotes.count { it.studentId == s.id } > 0 } }
        val notes = load().lessonNotes.filter { it.studentId == student.id }
        val gone = phone { deleting("Student") { students().delete(student) } }!!
        phone { students().save(student.copy(goals = "Learn a hymn")) }
        assertEquals(emptyList<DeletedRecord>(), phone { alreadyBack() })
        phone { putBack(gone) }
        assertEquals("Learn a hymn", load().students.first { it.id == student.id }.goals)
        assertEquals(notes.toSet(), load().lessonNotes.filter { it.studentId == student.id }.toSet())
    }

    @Test fun aLostAnswerDoesNotMakeTwoOfAnything() {
        fill()
        var lost = 0
        website.drops = { op, done -> op == "push" && done && lost++ < 1 }
        connect()
        assertEquals(1, lost)
        round()
        assertNull(state.trouble)
        browser.sync()
        assertAllAgree()
        assertEquals(load().clients.size, browser.find("clients").size)
    }

    @Test fun theWebsiteGettingInFirstIsReadFirst() {
        fill()
        connect()
        browser.sync()
        phone { clients().save(Client(name = "From the phone")) }
        browser.put(client("From the website"))
        var once = true
        website.before = { op -> if (op == "push" && once) { once = false; browser.sync() } }
        round()
        browser.sync()
        assertAllAgree()
        assertTrue(load().clients.map { it.name }.containsAll(listOf("From the phone", "From the website")))
    }

    /** The phone stopped after the records were saved, but before it was noted which is which. */
    @Test fun stoppingHalfWayIsSortedOutLater() {
        fill()
        connect()
        browser.sync()
        browser.put(client("Mia Hart"))
        browser.sync()
        val token = 12_345
        SyncStore(app).use { store ->
            val (id, _) = browser.find("clients").single { it.second["name"] == "Mia Hart" }
            val record = browser.local.getValue(id)
            // Not saved: it has to come in again.
            store.stage(token, mapOf(id to Kept("clients", 777, record)), emptyMap(), mapOf(SyncStore.SEQ to "${website.business.seq}"))
            round()
            assertEquals(1, load().clients.count { it.name == "Mia Hart" })
            assertNull(store.stagedToken)

            // Saved, together with the number that says so.
            val row = phone { clients().save(Client(name = "Noor Aziz")) }
            live.execSQL("PRAGMA application_id = $token")
            assertEquals(token, live.query("PRAGMA application_id").use { it.moveToFirst(); it.getInt(0) })
            val priya = website.keys.idFor("made up")
            val sent = client("Noor Aziz")
            website.save(priya to sent)
            store.stage(token, mapOf(priya to Kept("clients", row, sent)), emptyMap(), mapOf(SyncStore.SEQ to "${website.business.seq}"))
            both()
            assertEquals(1, load().clients.count { it.name == "Noor Aziz" })
        }
        assertAllAgree()
    }

    @Test fun invoiceNumbersCanSwapAndBeUsedAgain() {
        fill()
        connect()
        browser.sync()
        val (a, b) = browser.find("invoices")
        browser.edit(a.first, "number", b.second["number"])
        browser.edit(b.first, "number", a.second["number"])
        browser.sync()
        round()
        assertNull(state.trouble)
        both()
        assertAllAgree()

        // One is deleted, and a new one takes its number.
        val draft = browser.find("invoices").first { (id, _) -> browser.find("payments").none { it.second["invoiceId"] == id || it.second["creditInvoiceId"] == id } }
        assertTrue(browser.remove(draft.first))
        browser.put(draft.second.copy(r = draft.second.r + ("notes" to JsonPrimitive("The new one"))))
        browser.sync()
        round()
        assertNull(state.trouble)
        assertEquals("The new one", load().invoices.single { it.number == draft.second["number"] }.notes)
        // What was deleted shows the number it had.
        assertTrue(load().deleted.any { draft.second["number"]!! in it.title })
    }

    @Test fun twoInvoicesMadeOfflineGetDifferentNumbers() {
        fill()
        connect()
        browser.sync()
        val number = DocumentKind.INVOICE.number(load().settings.nextInvoiceNumber)
        val mine = phone { invoices().save(load().invoices.first().copy(id = 0, kind = DocumentKind.INVOICE, number = "", status = DocumentStatus.DRAFT, quoteId = null, bookingId = null), emptyList()) }
        val given = browser.find("invoices").first().second
        browser.put(given.copy(r = given.r + mapOf("kind" to JsonPrimitive("INVOICE"), "number" to JsonPrimitive(number), "status" to JsonPrimitive("SENT"), "notes" to JsonPrimitive("Theirs"))))
        browser.sync()
        both()
        assertAllAgree()
        assertEquals("Theirs", load().invoices.single { it.number == number }.notes)
        assertNotEquals(number, load().invoices.single { it.id == mine }.number)
        assertEquals(load().invoices.size, load().invoices.map { it.number }.toSet().size)
    }

    @Test fun recordsMadeSeparatelyAreAddedTogether() {
        val settings = shape.tables.getValue("settings").columns + STARTS.getValue("settings")
        website.save(website.keys.idFor("settings|1") to Record("settings", settings + ("businessName" to JsonPrimitive("Typed on the website"))), "a".repeat(32) to client("Typed on the website"))
        fill()
        phone { settings().update(load().settings.copy(businessName = "", abn = "51 824 753 556")) }
        val clients = load().clients.size
        connect()
        assertNull(state.question)
        assertEquals(clients + 1, load().clients.size)
        assertEquals("Typed on the website", load().settings.businessName)
        assertEquals("51 824 753 556", load().settings.abn)
        browser.sync()
        assertAllAgree()
    }

    /** The phone was lost. A backup is restored on a new one, which is then connected to the same website. */
    private fun connectARestoredPhone(): HarpyData {
        fill()
        connect()
        browser.sync()
        val (id, _) = browser.find("clients").first()
        browser.edit(id, "notes", "Newer, on the website")
        browser.put(client("Added since the backup"))
        browser.sync()
        runBlocking { sync.disconnect(everywhere = false) }
        SyncStore(app).use { it.clear() }
        val restored = load()
        connect()
        assertEquals(SyncQuestion.BOTH, state.question)
        assertEquals(restored.clients, load().clients)
        return restored
    }

    @Test fun aRestoredPhoneCanTakeTheWebsitesRecords() {
        val restored = connectARestoredPhone()
        val sent = website.business.seq
        round()
        assertEquals("Nothing is sent before there is an answer", sent, website.business.seq)
        answer(Keep.WEBSITE)
        assertNull(state.question)
        assertNull(state.trouble)
        assertEquals(restored.clients.size + 1, load().clients.size)
        assertEquals(1, load().clients.count { it.notes == "Newer, on the website" })
        both()
        assertAllAgree()

        // A change of mind brings back what the phone had, and asks again.
        runBlocking { withTimeout(30_000) { app.backups.undoRestore(); app.backups.restore.first { it is RestoreStep.Done }; sync.state.first { it.question != null } } }
        assertEquals(restored.clients, load().clients)
        assertEquals(SyncQuestion.RESTORED, state.question)
        answer(Keep.PHONE)
        both()
        assertEquals(restored.clients, load().clients)
        assertEquals(restored.clients.size, browser.find("clients").size)
        assertAllAgree()
    }

    @Test fun aRestoredPhoneCanKeepItsOwnRecords() {
        val restored = connectARestoredPhone()
        // The answer still counts if the connection drops the first time.
        website.drops = { op, _ -> op == "push" }
        answer(Keep.PHONE)
        assertEquals(SyncTrouble.OFFLINE, state.trouble)
        assertEquals(SyncQuestion.BOTH, state.question)
        website.drops = { _, _ -> false }
        answer(Keep.PHONE)
        assertNull(state.question)
        browser.sync()
        assertEquals(restored.clients, load().clients)
        assertAllAgree()
    }

    /** The records change all at once, and a round that is under way must not take that for the harpist's own changes. */
    @Test fun nothingIsSentWhileABackupIsBeingRestored() {
        fill()
        connect()
        answer(Keep.WEBSITE)
        val before = load()
        phone { clients().save(Client(name = "Added since the backup")) }
        both()
        val sent = website.business.seq
        var restoring = false
        website.drops = { op, _ ->
            if (op == "pull" && !restoring) {
                restoring = true
                app.backups.undoRestore()
                runBlocking { withTimeout(30_000) { while (load().clients.size > before.clients.size) delay(20) } }
            }
            false
        }
        round()
        runBlocking { withTimeout(30_000) { app.backups.restore.first { it is RestoreStep.Done } } }
        assertEquals(SyncQuestion.RESTORED, state.question)
        assertEquals("Nothing is sent before there is an answer", sent, website.business.seq)
        assertEquals(before.clients, load().clients)
        answer(Keep.WEBSITE)
        assertEquals(1, load().clients.count { it.name == "Added since the backup" })
        assertAllAgree()
    }

    /** Syncing is turned off, an older backup is restored, and syncing is turned on again with the same code. */
    @Test fun aRestoreMadeWhileApartIsAskedAboutToo() {
        fill()
        connect()
        // The records from before, which undoing brings back.
        answer(Keep.WEBSITE)
        val before = load()
        phone { clients().save(Client(name = "Added since the backup")) }
        both()
        runBlocking {
            sync.disconnect(everywhere = false)
            withTimeout(30_000) { app.backups.undoRestore(); app.backups.restore.first { it is RestoreStep.Done } }
        }
        assertNull("There is nothing to ask while it is off", state.question)
        assertEquals(before.clients.size, load().clients.size)
        connect()
        assertEquals(SyncQuestion.RESTORED, state.question)
        assertEquals("Nothing has been deleted from the website", before.clients.size + 1, website.records().values.count { it.t == "clients" })
        answer(Keep.WEBSITE)
        assertEquals(before.clients.size + 1, load().clients.size)
        both()
        assertAllAgree()
    }

    @Test fun anEmptiedWebsiteDoesNotEmptyThePhone() {
        fill()
        connect()
        val before = load()
        website.save(*website.records().filterValues { it.t != "settings" }.keys.map { it to null }.toTypedArray())
        round()
        assertEquals(SyncQuestion.WEBSITE_EMPTIED, state.question)
        assertEquals(before.copy(untoldChanges = emptyList()), load().copy(untoldChanges = emptyList()))
        answer(Keep.PHONE)
        browser.sync()
        assertEquals(before.clients.size, browser.find("clients").size)
        assertAllAgree()
    }

    @Test fun anEmptiedPhoneDoesNotEmptyTheWebsite() {
        fill()
        connect()
        browser.sync()
        val before = load()
        val sent = website.business.seq
        live.run { shape.tables.keys.reversed().forEach { if (it != "settings") execSQL("DELETE FROM `$it`") } }
        round()
        assertEquals(SyncQuestion.PHONE_EMPTIED, state.question)
        assertEquals(sent, website.business.seq)
        answer(Keep.WEBSITE)
        assertEquals(before.clients.map { it.name }, load().clients.map { it.name })
        assertEquals(before.bookings.size, load().bookings.size)
        assertEquals(before.invoiceLines.size, load().invoiceLines.size)
        browser.sync()
        assertAllAgree()
    }

    @Test fun photosAndPdfsAreCopiedBothWays() {
        fill()
        val photo = ByteArray(4_100_000) { (it % 251).toByte() }
        File(app.filesDir, "receipts").mkdirs()
        File(app.filesDir, "receipts/receipt-a.jpg").writeBytes(photo)
        phone { expenses().save(load().expenses.first().copy(receiptFile = "receipt-a.jpg")); expenses().save(load().expenses.last().copy(receiptFile = "receipt-lost.jpg")) }
        connect()
        val id = website.keys.idFor("file|receipts/receipt-a.jpg")
        assertEquals(3, website.business.files.getValue(id).size)
        val there = SyncServer(website, website.host, website.keys)
        assertArrayEquals(photo, (0..2).map { there.getPart(id, it, 3) }.reduce(ByteArray::plus))
        assertEquals(0, state.filesLeft)
        assertNull(state.trouble)

        // One from the website, which was cut off the first time.
        val logo = "A logo".toByteArray()
        there.putPart(website.keys.idFor("file|brand/logo-b.png"), 0, 1, logo)
        browser.sync()
        val branding = website.keys.idFor("branding|1")
        browser.edit(branding, "logoFile", "logo-b.png")
        browser.sync()
        var cut = true
        website.drops = { op, done -> op == "file" && done && cut.also { cut = false } }
        round()
        sync.lookForFilesAgain()
        round()
        assertArrayEquals(logo, File(app.filesDir, "brand/logo-b.png").readBytes())
        // Nothing is fetched or sent twice.
        website.asked.clear()
        round()
        assertFalse("file" in website.asked)

        // The website swaps the receipt for another one.
        there.putPart(website.keys.idFor("file|receipts/receipt-c.pdf"), 0, 1, logo)
        browser.sync()
        browser.edit(browser.find("expenses").single { it.second["receiptFile"] == "receipt-a.jpg" }.first, "receiptFile", "receipt-c.pdf")
        browser.sync()
        sync.lookForFilesAgain()
        round()
        assertTrue(File(app.filesDir, "receipts/receipt-c.pdf").exists())
        assertFalse(File(app.filesDir, "receipts/receipt-a.jpg").exists())
    }

    @Test @Config(shadows = [ShadowPdfRenderer::class, ShadowPdfRenderer.Page::class])
    fun thePagesOfSheetMusicFromTheWebsiteAreCounted() {
        fill()
        connect()
        browser.sync()
        SyncServer(website, website.host, website.keys).putPart(website.keys.idFor("file|sheets/sheet-a.pdf"), 0, 1, "%PDF pages=3".toByteArray())
        val sheet = browser.put(Record("sheets", mapOf("songId" to JsonPrimitive(browser.find("songs").first().first), "file" to JsonPrimitive("sheet-a.pdf"), "pages" to JsonPrimitive(1))))
        browser.sync()
        both()
        assertEquals(3, load().sheets.single().pages)
        assertEquals("3", website.records().getValue(sheet)["pages"])
    }

    /** The website, or another phone, can have a newer Harpy than this one. */
    @Test fun whatThisVersionDoesNotKnowIsNeverLost() {
        fill()
        connect()
        browser.sync()
        val (id, was) = browser.find("clients").first { it.second["name"] == load().clients.first().name }
        val strange = "f".repeat(32)
        website.save(id to was.copy(r = was.r + ("birthday" to JsonPrimitive(42))), strange to Record("lucky_charms", mapOf("name" to JsonPrimitive("Clover"))))
        round()
        phone { clients().save(load().clients.first().copy(phone = "0400 999 999")) }
        round()
        assertNull(state.trouble)
        assertEquals("42", website.records().getValue(id)["birthday"])
        assertEquals("0400 999 999", website.records().getValue(id)["phone"])
        assertEquals("Clover", website.records().getValue(strange)["name"])

        // An update to Harpy brings a new column, which starts out empty here. That isn't a change to send.
        SyncStore(app).use { store ->
            val known = shape.tables.mapValues { (table, its) -> its.columns.keys - if (table == "clients") setOf("greetingName") else emptySet() }
            store[SyncStore.COLUMNS] = kotlinx.serialization.json.Json.encodeToString(known)
            val kept = store.records().getValue(id)
            val newer = kept.base!!.copy(r = kept.base.r + ("greetingName" to JsonPrimitive("Mimi")))
            store.keep(mapOf(id to kept.copy(base = newer)), emptyMap(), emptyMap())
            website.save(id to newer)
        }
        round()
        assertEquals("Mimi", load().clients.first().greetingName)
        assertEquals("Mimi", website.records().getValue(id)["greetingName"])
        assertTrue(load().clients.drop(1).all { it.greetingName.isEmpty() })
    }

    /** Before 1.25 a package had one price, so a phone that hasn't been updated knows nothing of the others. */
    @Test fun anOlderPhoneThatChangesAPackageKeepsItsPriceForEachHarp() {
        fill()
        phone { invoices().save(ServicePackage(1, "Ceremony", priceCents = 65_000).byHarp(65_000, 50_000)); bookings().save(load().bookings.first().copy(harp = HarpType.LEVER, packageId = 1, feeCents = 50_000, paCents = 15_000)) }
        connect()
        browser.sync()
        val newer = mapOf("packages" to setOf("pedalCents", "leverCents", "isPa"), "bookings" to setOf("harp", "packageId", "paCents"))
        val older = Shape(shape.tables.mapValues { (table, its) -> TableShape(its.key, its.links.filterKeys { it !in newer[table].orEmpty() }, its.columns - newer[table].orEmpty()) })
        phone { invoices().save(load().packages.single { it.id == 1L }.copy(name = "Ceremony, up to 1 hour", priceCents = 70_000)); bookings().save(load().bookings.first().copy(notes = "Ask for Jo")) }
        // What it would send.
        val sent = SyncStore(app).use { store -> live.read(older, store.records(), store.runs(), idFor = website.keys::idFor) }.local
        val (id, item) = sent.entries.single { it.value["name"] == "Ceremony, up to 1 hour" }
        assertEquals(listOf("70000", "65000", "50000"), listOf("priceCents", "pedalCents", "leverCents").map { item[it] })
        assertEquals(listOf("Ask for Jo", "LEVER", id, "15000"), sent.values.single { it["notes"] == "Ask for Jo" }.let { booking -> listOf("notes", "harp", "packageId", "paCents").map { booking[it] } })

        // Once it's updated, the prices that it didn't know about are waiting for it. Its new columns start out empty.
        SyncStore(app).use { store -> store[SyncStore.COLUMNS] = kotlinx.serialization.json.Json.encodeToString(older.tables.mapValues { it.value.columns.keys }) }
        live.execSQL("UPDATE packages SET pedalCents = NULL, leverCents = NULL, isPa = 0")
        live.execSQL("UPDATE bookings SET harp = NULL, packageId = NULL, paCents = NULL")
        round()
        assertNull(state.trouble)
        val now = load()
        assertEquals(listOf(70_000L, 50_000L), HARPS.map { now.packages.single { it.id == 1L }.priceOn(it) })
        assertEquals(listOf(HarpType.LEVER, 1L, 50_000L, 15_000L), now.bookings.first().run { listOf(harp, packageId, feeCents, paCents) })
        assertEquals("50000", website.records().getValue(id)["leverCents"])
        browser.sync()
        assertAllAgree()
    }

    @Test fun aRecordThatHasToWaitDoesNotHoldUpTheRest() {
        fill()
        connect()
        browser.sync()
        val waiting = "e".repeat(32)
        website.save(waiting to booking("For a client that hasn't come yet", "d".repeat(32)))
        round()
        assertNull(state.trouble)
        phone { clients().save(load().clients.first().copy(phone = "0400 999 999")) }
        round()
        assertNull(state.trouble)
        assertEquals(1, website.records().values.count { it["phone"] == "0400 999 999" })
        website.save("d".repeat(32) to client("Late"))
        round()
        assertNull(state.trouble)
        assertEquals("Late", load().run { client(bookings.single { it.title == "For a client that hasn't come yet" }.clientId)?.name })
    }

    @Test fun aLockedYearIsNotChangedQuietly() {
        fill()
        phone { expenses().save(Expense(date = year.firstDay, supplier = "Strings Direct", category = ExpenseCategory.entries.first(), amountCents = 5_000)); tax().save(load().detailsFor(year).copy(locked = true)) }
        connect()
        browser.sync()
        browser.edit(browser.find("clients").first().first, "notes", "No money in this")
        browser.sync()
        round()
        assertNull(state.lockedYear)
        browser.edit(browser.find("expenses").single { it.second["amountCents"] == "5000" }.first, "amountCents", 6_000)
        browser.sync()
        round()
        assertEquals(year, state.lockedYear)
        assertEquals("A locked year has changed", state.attention(System.currentTimeMillis())!!.title)
        runBlocking { sync.lockedYearSeen().join() }
        assertNull(state.lockedYear)
    }

    @Test fun aSignalThatComesBackIsUsedAtOnce() {
        connect()
        sync.opened()
        website.drops = { _, _ -> true }
        phone { clients().save(Client(name = "Mia")) }
        fun wait(what: String, check: () -> Boolean) = repeat(200) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); if (check()) return; Thread.sleep(50) }.also { throw AssertionError(what) }
        wait("trouble") { state.trouble == SyncTrouble.OFFLINE && !state.busy }
        website.drops = { _, _ -> false }
        val connections = app.getSystemService(ConnectivityManager::class.java)
        wait("listening") { shadowOf(connections).networkCallbacks.isNotEmpty() }
        val good = NetworkCapabilities().also { shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) }
        shadowOf(connections).networkCallbacks.forEach { it.onCapabilitiesChanged(connections.activeNetwork!!, good) }
        wait("sent") { state.trouble == null && website.records().values.any { it["name"] == "Mia" } }
        sync.left()
    }

    @Test fun stoppingKeepsEverythingAndCanBeUndone() = runBlocking {
        fill()
        connect()
        browser.sync()
        assertNull(sync.disconnect(everywhere = false))
        assertFalse(state.on)
        val before = load()
        app.db.clients().save(Client(name = "Added while apart"))
        browser.put(client("Added on the website"))
        browser.sync()
        round()
        assertEquals(before.clients.size + 1, load().clients.size)
        // The same code carries on from there, without asking anything.
        connect()
        assertNull(state.question)
        assertEquals(before.clients.size + 2, load().clients.size)
        browser.sync()
        assertAllAgree()

        assertNull(sync.disconnect(everywhere = true))
        assertTrue(website.businesses.isEmpty())
        assertEquals(before.clients.size + 2, load().clients.size)
        assertNull(File(syncFolder(app), "login").takeIf { it.exists() })
    }

    @Test fun anOnlineCopyRemovedElsewhereStopsSyncing() {
        fill()
        connect()
        website.businesses.clear()
        val before = load()
        round()
        assertEquals(SyncTrouble.GONE, state.trouble)
        assertEquals(before, load())
        website.asked.clear()
        round()
        assertEquals("It doesn't keep trying", emptyList<String>(), website.asked)
        assertEquals("Syncing has stopped", state.attention(System.currentTimeMillis())!!.title)
    }

    @Test fun aWebsiteThatMakesNoSenseChangesNothing() {
        fill()
        connect()
        val before = load()
        // An invoice without a client can't be kept.
        website.save("b".repeat(32) to Record("invoices", mapOf("number" to JsonPrimitive("X-1"), "clientId" to JsonPrimitive("nobody"))), "c".repeat(32) to client("Fine"))
        phone { clients().save(Client(name = "Still here")) }
        round()
        assertNull(state.trouble)
        assertEquals(before.invoices, load().invoices)
        assertTrue(load().clients.map { it.name }.containsAll(listOf("Fine", "Still here")))
        assertEquals("It stays where it was", "X-1", website.records().getValue("b".repeat(32))["number"])
        repeat(2) { round() }
        assertNotNull(website.records()["b".repeat(32)])
    }

    @Test fun manyRecordsArriveInPages() {
        website.page = 7
        fill()
        connect()
        runBlocking { sync.disconnect(everywhere = false) }
        SyncStore(app).use { it.clear() }
        phone { withTransaction { shape.tables.keys.reversed().forEach { live.execSQL("DELETE FROM `$it`") } } }
        connect()
        browser.sync()
        assertAllAgree()
        assertEquals(dataForEveryScreen().bookings.size, load().bookings.size)
    }
}

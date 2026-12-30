package app.harpy.feature.sync

import androidx.test.core.app.ApplicationProvider
import app.harpy.TestHarpyApp
import app.harpy.data.*
import app.harpy.feature.email.FakeProvider
import app.harpy.feature.email.Web
import app.harpy.insert
import app.harpy.ui.dataForEveryScreen
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.URI
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The phone's side with the real server, over a connection that drops one request in eight. It only
 * runs when it is given a website on this computer: start one with `npx wrangler dev --local-protocol
 * https` and add `-Pwebsite=https://localhost:8787`. With `-Pcode=` and the code from that website in
 * a browser it stays connected and keeps changing things, until a client called Goodbye is added there.
 */
@RunWith(RobolectricTestRunner::class)
class RealWebsiteTest {
    private val app: TestHarpyApp = ApplicationProvider.getApplicationContext()
    private val live get() = app.db.openHelper.writableDatabase
    private val shape by lazy { live.shape() }
    private val random = Random(8)

    /** `wrangler dev` signs its own certificate. */
    private val trusting: SSLSocketFactory = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) = Unit
            override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) = Unit
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
        }), SecureRandom())
    }.socketFactory

    private var drops = false
    private val web = object : Web(trusting) {
        override fun ask(method: String, address: String, headers: Map<String, String>, body: ByteArray?): Reply {
            drop()
            return super.ask(method, address, headers, body).also { drop() }
        }
        override fun fetch(address: String, headers: Map<String, String>, out: OutputStream): Reply { drop(); return super.fetch(address, headers, out) }
        private fun drop() { if (drops && random.nextInt(16) == 0) throw IOException("Dropped") }
    }

    @Test fun theRealServerKeepsTheSame() = runBlocking {
        val address = System.getProperty("harpy.website").orEmpty()
        assumeTrue(address.isNotEmpty())
        HttpsURLConnection.setDefaultHostnameVerifier { _, _ -> true }
        val host = URI(address).authority
        val given = System.getProperty("harpy.code").orEmpty()
        val code = readCode(given.ifEmpty { "ABCDEFGHJKLMNPQRSTUVWXYZ".toList().shuffled(SecureRandom()).joinToString("") })!!
        val keys = SyncKeys(code)
        if (given.isEmpty()) assertTrue(web.ask("POST", "$address/api/${keys.business}/start", mapOf("Authorization" to "Bearer ${keys.token}", "Content-Type" to "application/json"), "{}".toByteArray()).good)

        app.db.insert(dataForEveryScreen())
        // Bigger than one part.
        val photo = Random(1).nextBytes(4_300_000)
        File(app.filesDir, "receipts").mkdirs()
        File(app.filesDir, "receipts/big.jpg").writeBytes(photo)
        val sheet = javaClass.getResource("/stand-ins-2025.pdf")!!.readBytes()
        File(app.filesDir, "sheets").mkdirs()
        File(app.filesDir, "sheets/canon.pdf").writeBytes(sheet)
        // The one that a sample gig has.
        val demo = Random(2).nextBytes(1_200_000)
        File(app.filesDir, "demos").mkdirs()
        File(app.filesDir, "demos/demo-1.mp3").writeBytes(demo)
        app.db.expenses().save(Expense(0, 20_800, "Strings Direct", amountCents = 4_550, receiptFile = "big.jpg"))
        app.db.music().addSheets(1, listOf(Sheet(songId = 1, file = "canon.pdf")))

        val sync = Sync(app, FakeProvider.Backwards, web).also { it.start() }
        sync.state.first { it.ready }
        assertNull(sync.connect(host, code))
        drops = true
        suspend fun round() { sync.markChanged(); sync.lookForFilesAgain(); sync.now().join() }
        if (given.isEmpty()) repeat(20) { n -> live.execSQL("UPDATE bookings SET notes = 'Round $n' WHERE id = ${1 + n % 5}"); round() }
        else for (n in 1..300) {
            assertNull(sync.state.value.question)
            live.execSQL("UPDATE bookings SET notes = 'Round $n' WHERE id = 1")
            round()
            if (app.db.load().clients.any { it.name == "Goodbye" }) break
            assertTrue("Nobody said goodbye", n < 300)
            delay(1_000)
        }
        drops = false
        repeat(3) { round() }
        assertNull(sync.state.value.trouble)

        val server = SyncServer(web, host, keys)
        val there = mutableMapOf<String, Record>()
        var page = server.pull(0)
        while (true) {
            page.records.forEach { (id, sealed) -> if (sealed != null) there[id] = keys.openRecord(id, sealed) }
            if (page.more) page = server.pull(page.seq) else break
        }
        val here = SyncStore(app).use { live.read(shape, it.records(), it.runs(), idFor = keys::idFor) }.local
        val merge = Merge(shape)
        assertEquals(there.keys, here.keys)
        for ((id, record) in there) assertTrue("$record\n${here[id]}", merge.same(record, here.getValue(id)))
        assertEquals(0, live.query("PRAGMA foreign_key_check").use { it.count })
        for ((path, bytes) in listOf("receipts/big.jpg" to photo, "sheets/canon.pdf" to sheet, "demos/demo-1.mp3" to demo)) {
            val id = keys.idFor("file|$path")
            val parts = SyncServer.partsOf(bytes.size.toLong())
            assertArrayEquals(path, bytes, (0..<parts).map { server.getPart(id, it, parts) }.reduce(ByteArray::plus))
        }
        // Every photo, PDF and recording from the website is on the phone by now.
        here.values.files().forEach { assertTrue(it, File(app.filesDir, it).exists()) }
        println("Synced ${there.size} records, ${there.values.count { it.t == "clients" }} of them clients")
    }
}

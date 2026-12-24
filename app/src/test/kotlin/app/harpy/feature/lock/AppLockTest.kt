package app.harpy.feature.lock

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class AppLockTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var time = 1_700_000_000_000L
    private var awake = 5_000L

    /** Like starting the app again. */
    private fun start() = AppLock(context, { time }, { awake }, iterations = 10)
    private fun AppLock.pin(text: String) = runBlocking { setPin(text) }
    private fun AppLock.type(text: String) = runBlocking { enter(text) }
    private fun AppLock.away(minutes: Double) { left(); awake += (minutes * 60_000).toLong(); returned() }

    @Test fun opensWithoutAPinUntilThereIsOne() {
        val lock = start()
        assertFalse(lock.locked.value)
        lock.away(600.0)
        assertFalse(lock.locked.value)
        lock.pin("4821")
        assertFalse("setting one doesn't shut the door", lock.locked.value)
        assertTrue(start().locked.value)
    }

    @Test fun locksAfterTheChosenTime() {
        val lock = start().apply { pin("4821") }
        lock.away(0.5)
        assertFalse(lock.locked.value)
        lock.away(1.0)
        assertTrue(lock.locked.value)
        assertEquals(PinResult.Wrong, lock.type("4820"))
        assertTrue(lock.locked.value)
        assertEquals(PinResult.Right, lock.type("4821"))
        assertFalse(lock.locked.value)
        lock.setAfterMinutes(0)
        lock.away(0.0)
        assertTrue(lock.locked.value)
    }

    @Test fun manyWrongTriesMeanWaitingLongerEachTime() {
        start().pin("4821")
        val lock = start()
        repeat(4) { assertEquals(PinResult.Wrong, lock.type("0000")) }
        assertEquals(PinResult.Wait(30), lock.type("0000"))
        assertEquals("the right one has to wait too", PinResult.Wait(30), lock.type("4821"))
        time += 10_000
        assertEquals("closing the app doesn't help", PinResult.Wait(20), start().type("4821"))
        time += 20_000
        assertEquals(PinResult.Wait(60), lock.type("1111"))
        // A clock set back years must not lock the harpist out for years.
        time -= 100L * 86_400_000
        assertEquals(PinResult.Wait(3600), lock.type("4821"))
        time += 100L * 86_400_000 + 60_000
        assertEquals(PinResult.Right, lock.type("4821"))
        assertEquals("the count starts again", PinResult.Wrong, lock.type("0000"))
    }

    @Test fun changingKeepsTheChoicesAndRemovingForgetsEverything() {
        val lock = start().apply { pin("4821"); setAfterMinutes(15); setFingerprint(true); pin("123456") }
        assertEquals(listOf(15, true, 6), lock.settings.value!!.let { listOf(it.afterMinutes, it.fingerprint, it.digits) })
        assertEquals(PinResult.Wrong, lock.type("4821"))
        assertEquals(PinResult.Right, lock.type("123456"))
        lock.remove()
        assertNull(start().settings.value)
        assertFalse(start().locked.value)
    }

    @Test fun thePinIsNotWrittenDownAndNotBackedUp() {
        start().pin("48217")
        val file = File(context.noBackupFilesDir, "lock/lock.json")
        assertFalse(file.readText().contains("48217"))
    }

    @Test fun easyPinsArePointedOut() {
        assertTrue(listOf("0000", "1234", "9876", "777777").all(AppLock::isEasyToGuess))
        assertFalse(listOf("4821", "1235", "1122").any(AppLock::isEasyToGuess))
        assertEquals(listOf(false, true, true, false, false), listOf("123", "1234", "12345678", "123456789", "12a4").map(AppLock::isUsable))
        assertEquals(listOf("1 second", "30 seconds", "1 minute", "2 minutes", "15 minutes", "60 minutes"), listOf(1L, 30, 60, 61, 900, 3600).map(::waitText))
    }
}

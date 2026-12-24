package app.harpy

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.harpy.data.TaxYearDetails
import app.harpy.platform.SheetFiles
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class HarpyViewModelTest {
    private val app = ApplicationProvider.getApplicationContext<HarpyApp>()
    private val viewModel = HarpyViewModel(app)

    private fun waitFor(what: String, check: () -> Boolean) {
        val giveUp = System.nanoTime() + 10_000_000_000
        while (!check()) {
            check(System.nanoTime() < giveUp) { "Still waiting for $what" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    @Test fun changesAreMadeInTheOrderTheyWereAskedFor() {
        val done = mutableListOf<Int>()
        // The first ones are the slowest, so they would finish last if they ran side by side.
        repeat(20) { i -> viewModel.write { delay(20L - i); synchronized(done) { done += i } } }
        waitFor("20 changes") { synchronized(done) { done.size } == 20 }
        assertEquals((0..19).toList(), done)
    }

    @Test fun theLastPencilStrokeIsWhatStays() {
        runBlocking<Unit> { app.db.tax().save(TaxYearDetails(2025, locked = true)) }
        repeat(25) { i -> viewModel.keepFile { SheetFiles.saveMarks(app, "sheet.pdf", 0, "stroke $i") } }
        waitFor("the last stroke") { runBlocking { SheetFiles.loadMarks(app, "sheet.pdf", 0) } == "stroke 24" }
        Thread.sleep(50)
        assertEquals("stroke 24", runBlocking { SheetFiles.loadMarks(app, "sheet.pdf", 0) })
    }

    @Test fun aSlowDownloadHoldsUpNothing() {
        val arrives = CompletableDeferred<Unit>()
        var saved = false
        var copied = false
        viewModel.keepFile(then = { _: Unit -> copied = true }) { arrives.await() }
        viewModel.write(then = { _: Unit -> saved = true }) { }
        waitFor("the change") { saved }
        assertEquals(false, copied)
        arrives.complete(Unit)
        waitFor("the file") { copied }
    }
}

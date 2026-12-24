package app.harpy.feature.music

import android.os.Looper
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.HarpyViewModel
import app.harpy.SampleData
import app.harpy.data.HarpyData
import app.harpy.data.HarpyDb
import app.harpy.insert
import app.harpy.ui.HarpyRoot
import app.harpy.ui.HarpyTheme
import kotlinx.coroutines.runBlocking
import org.robolectric.Shadows.shadowOf

/** Like openHarpy, but on the real database, so what a test saves comes back to the screen. */
class LiveApp(private val compose: ComposeContentTestRule, route: String, start: HarpyData = SampleData.create(), dark: Boolean = false) {
    private val app = ApplicationProvider.getApplicationContext<HarpyApp>()

    init {
        runBlocking {
            app.db.insert(start)
            start.sheets.groupBy { it.songId }.forEach { (song, sheets) -> app.db.music().addSheets(song, sheets) }
        }
        val viewModel = HarpyViewModel(app)
        compose.setContent {
            val data by viewModel.data.collectAsState()
            HarpyTheme(dark) { data?.let { HarpyRoot(it, viewModel, route) } }
        }
        waitUntil { viewModel.data.value != null }
        compose.waitForIdle()
    }

    /** Lets anything being read from files arrive. */
    fun settle() = repeat(15) {
        Thread.sleep(20)
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }

    /** Changes the records the way a screen would. */
    fun write(block: suspend HarpyDb.() -> Unit) = runBlocking { app.db.block() }

    fun load(): HarpyData = runBlocking { app.db.load() }

    /** Waits for a write to land and hands back the records. */
    fun until(check: (HarpyData) -> Boolean): HarpyData {
        waitUntil { check(load()) }
        compose.waitForIdle()
        return load()
    }

    /** Says what was on the screen if [text] never comes, because a test that seldom fails is hard to look into later. */
    fun untilShown(text: String) = try {
        waitUntil { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    } catch (e: ComposeTimeoutException) {
        val shown = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].joinToString(" ") + " at " + it.boundsInRoot }
        throw AssertionError("\"$text\" never came. On the screen: $shown", e)
    }

    /** Database results come back through the main looper, which Compose's own waiting doesn't run. */
    private fun waitUntil(check: () -> Boolean) = compose.waitUntil(10_000) {
        shadowOf(Looper.getMainLooper()).idle()
        check()
    }
}

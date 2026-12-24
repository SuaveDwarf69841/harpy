package app.harpy.ui

import android.os.Looper
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.HarpyViewModel
import app.harpy.feature.backup.copyTo
import app.harpy.feature.backup.replaceWith
import app.harpy.insert
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * Taps every button on every screen, and types nonsense into every form, with the largest text on a
 * small phone. Nothing may crash, and whatever a button opens may not have [problems]. It takes a
 * few minutes, so it only runs when asked for: `./gradlew testDebugUnitTest -Ptaps --tests '*TapEverything*'`.
 * The screens are shared out between classes, so that they can run side by side.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w320dp-h5000dp-xhdpi")
abstract class TapEverything(part: Int) {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<HarpyApp>()
    private val viewModel by lazy { HarpyViewModel(app) }
    private val routes = everyRoute.filterIndexed { i, _ -> i % PARTS == part }

    private var route by mutableStateOf<String?>(null)
    private var visit by mutableIntStateOf(0)
    private val start by lazy { runBlocking { app.db.load() } }
    private val startFile = File(app.cacheDir, "start.db")
    private val thrown = mutableListOf<Throwable>()
    private val found = mutableListOf<String>()

    @Before fun open() {
        assumeTrue(System.getProperty("harpy.taps") == "true")
        val keep = Thread.UncaughtExceptionHandler { _, e -> synchronized(thrown) { thrown += e } }
        Thread.setDefaultUncaughtExceptionHandler(keep)
        Thread.currentThread().uncaughtExceptionHandler = keep
        RuntimeEnvironment.setFontScale(2f)
        runBlocking<Unit> { app.db.insert(dataForEveryScreen()); app.db.copyTo(startFile) }
        start
        compose.setContent {
            val data by viewModel.data.collectAsState()
            HarpyTheme { data?.let { key(visit) { HarpyRoot(it, viewModel, route) } } }
        }
        settle(20)
    }

    private fun settle(times: Int = 3) = repeat(times) { Thread.sleep(4); shadowOf(Looper.getMainLooper()).idle(); compose.waitForIdle() }

    /** Opens [to] afresh, with the records as they were at the start. */
    private fun visit(to: String) {
        if (runBlocking { app.db.load() } != start) {
            runBlocking<Unit> { app.db.replaceWith(startFile, File(app.cacheDir, "before.db").apply { delete() }) }
            settle()
        }
        viewModel.notice.value?.let(viewModel::noticeSeen)
        route = to
        visit++
        settle(2)
    }

    private fun attempt(what: String, look: Boolean = true, act: () -> Unit) {
        try {
            act()
            settle()
            if (look) found += compose.problems().map { "$what: $it" }
        } catch (e: Exception) {
            synchronized(thrown) { thrown += e }
        }
        synchronized(thrown) { found += thrown.map { "$what: $it\n${it.stackTrace.take(12).joinToString("\n") { line -> "    $line" }}" }; thrown.clear() }
    }

    @Test fun everyButton() {
        routes.forEach { to ->
            visit(to)
            repeat(compose.clickable().size) { i ->
                if (i > 0) visit(to)
                val button = compose.clickable().getOrNull(i) ?: return@repeat
                attempt("$to > ${words(button).take(60)}") { compose.runOnUiThread { button.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() } }
            }
        }
        assertEquals("", found.joinToString("\n"))
    }

    @Test fun nonsenseInEveryForm() {
        routes.forEach { to ->
            NONSENSE.forEach nonsense@{ text ->
                visit(to)
                val fields = compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size
                if (fields == 0) return@nonsense
                attempt("$to with “${text.take(20)}”", look = false) {
                    repeat(fields) { i ->
                        val field = compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().getOrNull(i) ?: return@repeat
                        compose.runOnUiThread { field.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(text)) }
                        compose.waitForIdle()
                    }
                    val save = compose.clickable().firstOrNull { words(it) in listOf("Save", "Continue", "Connect") }
                    compose.runOnUiThread { save?.config?.getOrNull(SemanticsActions.OnClick)?.action?.invoke() }
                    settle(6)
                }
            }
        }
        assertEquals("", found.joinToString("\n"))
    }

    private companion object {
        const val PARTS = 4
        val NONSENSE = listOf("", " ", "0", "-1", "99999999999999999999", "9999999.99", "🎵 \"O'Neil\" <b>&amp; ß", "word ".repeat(120))
    }
}

class TapEverythingPart0Test : TapEverything(0)
class TapEverythingPart1Test : TapEverything(1)
class TapEverythingPart2Test : TapEverything(2)
class TapEverythingPart3Test : TapEverything(3)

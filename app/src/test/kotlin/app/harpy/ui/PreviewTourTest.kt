package app.harpy.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.HarpyViewModel
import app.harpy.SampleData
import app.harpy.insert
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Walks the app with sample data, photographing every screen and noting which taps lead where, so
 * scripts/build-preview.py can make a web page to tap through. Only runs with -Ppreview=light or dark.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h4000dp-xhdpi")
class PreviewTourTest {
    @get:Rule val compose = createComposeRule()

    /** Position in dp from the top left of the picture. */
    @Serializable private data class Spot(val x: Float, val y: Float, val w: Float, val h: Float, val label: String, val to: String)

    @Serializable private data class Shot(val route: String, val image: String, val height: Float, val bar: Float, val spots: List<Spot>)

    private var visit by mutableIntStateOf(0)
    private var height by mutableStateOf(SCREEN)
    private var route by mutableStateOf<String?>(null)
    private lateinit var nav: NavHostController
    private val density = 2f

    @Test fun tour() {
        val theme = System.getProperty("harpy.preview").orEmpty()
        assumeTrue(theme.isNotEmpty())
        val out = File("build/preview/$theme").apply { deleteRecursively(); mkdirs() }
        val viewModel = HarpyViewModel(ApplicationProvider.getApplicationContext())
        val data = SampleData.create()
        // The tour also presses save buttons, and a booking can't be saved for a client who isn't there.
        runBlocking { ApplicationProvider.getApplicationContext<HarpyApp>().db.insert(data) }
        compose.setContent {
            key(visit) {
                nav = rememberNavController()
                HarpyTheme(theme == "dark") {
                    Box(Modifier.requiredSize(411.dp, height.dp).testTag("phone")) {
                        HarpyRoot(data, viewModel, route, { route = null }, nav)
                    }
                }
            }
        }

        val queue = ArrayDeque(listOf(Routes.HOME, Routes.EXPENSES, Routes.TRIPS))
        val seen = queue.toMutableSet()
        val shots = mutableListOf<Shot>()
        while (queue.isNotEmpty()) {
            val here = queue.removeFirst()
            open(here, SCREEN)
            while (canScroll() && height < 3_800f) {
                height += 120f
                compose.waitForIdle()
            }
            val tall = height
            open(here, tall)
            val image = here.replace(Regex("[^A-Za-z0-9]+"), "-") + ".png"
            compose.onNodeWithTag("phone").captureRoboImage(File(out, image))
            val bar = compose.onAllNodes(hasTestTag(BOTTOM_BAR)).fetchSemanticsNodes().maxOfOrNull { it.boundsInRoot.height / density } ?: 0f
            val origin = compose.onNodeWithTag("phone").fetchSemanticsNode().boundsInRoot

            val count = clickable().size
            val spots = (0 until count).mapNotNull { i ->
                open(here, tall)
                val node = clickable().getOrNull(i) ?: return@mapNotNull null
                val box = node.boundsInRoot
                val label = label(node)
                val click = node.config.getOrNull(SemanticsActions.OnClick)?.action ?: return@mapNotNull null
                val to = if (label == "Back") "back" else {
                    val ok = runCatching { compose.runOnUiThread { click() }; compose.waitForIdle() }.isSuccess
                    if (ok) current() else here
                }
                if (to == here) return@mapNotNull null
                if (to != "back" && seen.add(to)) queue += to
                Spot((box.left - origin.left) / density, (box.top - origin.top) / density, box.width / density, box.height / density, label, to)
            }
            shots += Shot(here, image, tall, bar, spots)
        }
        File(out, "tour.json").writeText(Json { prettyPrint = true }.encodeToString(shots))
    }

    private fun open(target: String, tall: Float) {
        visit++
        height = tall
        route = target.takeIf { it != Routes.HOME }
        compose.waitForIdle()
    }

    private fun canScroll() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        .fetchSemanticsNodes().any { val range = it.config[SemanticsProperties.VerticalScrollAxisRange]; range.maxValue() > range.value() }

    private fun clickable(): List<SemanticsNode> = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()

    private fun label(node: SemanticsNode): String {
        fun words(n: SemanticsNode): List<String> =
            n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + n.children.flatMap(::words)
        return words(node).distinct().joinToString(", ")
    }

    /** The current route with its arguments filled in and the unused ones left out. */
    private fun current(): String {
        val entry = nav.currentBackStackEntry!!
        val parts = entry.destination.route!!.split("?")
        fun value(name: String) = entry.arguments?.getString(name)
        val path = parts[0].replace(Regex("\\{(\\w+)\\}")) { value(it.groupValues[1]).orEmpty() }
        val query = parts.getOrNull(1).orEmpty().split("&").map { it.substringBefore("=") }.filter { it.isNotEmpty() && value(it) != null }
        return path + if (query.isEmpty()) "" else query.joinToString("&", "?") { "$it=${value(it)}" }
    }

    private companion object { const val SCREEN = 800f }
}

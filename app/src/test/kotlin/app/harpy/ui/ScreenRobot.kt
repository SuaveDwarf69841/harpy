package app.harpy.ui

import android.app.Application
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyViewModel
import app.harpy.SampleData
import app.harpy.data.HarpyData
import com.github.takahirom.roborazzi.captureRoboImage

/** Shows the real app, with [data], opened at [route]. */
fun ComposeContentTestRule.openHarpy(route: String? = null, data: HarpyData = SampleData.create(), dark: Boolean = false) {
    val viewModel = HarpyViewModel(ApplicationProvider.getApplicationContext<Application>())
    setContent { HarpyTheme(dark) { HarpyRoot(data, viewModel, route) } }
    waitForIdle()
}

/** Saves a picture to app/build/screenshots so the screen can be looked at. */
fun ComposeContentTestRule.screenshot(name: String) = onRoot().captureRoboImage("build/screenshots/$name.png")

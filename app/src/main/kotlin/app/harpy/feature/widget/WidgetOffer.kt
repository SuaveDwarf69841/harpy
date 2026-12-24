package app.harpy.feature.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.harpy.ui.ListRow

/** Asks the phone to put the widget on its home screen. Shows nothing when it is there already or the phone can't. */
@Composable
fun WidgetOffer() {
    val context = LocalContext.current
    var offer by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        offer = AppWidgetManager.getInstance(context)?.isRequestPinAppWidgetSupported == true && NextUpWidget.idsOf(context).isEmpty()
        onPauseOrDispose { }
    }
    if (offer) {
        ListRow("Add a widget to your home screen", detail = "Your next booking and when to leave, without opening Harpy", onClick = {
            AppWidgetManager.getInstance(context).requestPinAppWidget(ComponentName(context, NextUpWidget::class.java), null, null)
        })
    }
}

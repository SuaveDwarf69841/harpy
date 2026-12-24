package app.harpy

import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.harpy.feature.welcome.Welcome
import app.harpy.ui.HarpyRoot
import app.harpy.ui.HarpyTheme
import app.harpy.ui.LightStatusBarIcons
import app.harpy.ui.Routes

class MainActivity : ComponentActivity() {
    private val viewModel: HarpyViewModel by viewModels()
    private var openRoute by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) openRoute = routeFrom(intent)
        setContent {
            val data by viewModel.data.collectAsStateWithLifecycle()
            LaunchedEffect(data != null) {
                val loaded = data ?: return@LaunchedEffect
                if (savedInstanceState == null && openRoute == null && Welcome.isNeeded(this@MainActivity, loaded)) openRoute = Routes.WELCOME
            }
            HarpyTheme {
                val loaded = data
                // Until the records arrive, the opening screen shows through, and it is dark green in both themes.
                if (loaded == null) LightStatusBarIcons() else HarpyRoot(loaded, viewModel, openRoute, onRouteOpened = { openRoute = null })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openRoute = routeFrom(intent)
    }

    private fun routeFrom(intent: Intent): String? =
        sharedReceipt(intent)?.let { Routes.editExpense(shared = it) } ?: intent.getStringExtra(EXTRA_ROUTE)?.takeIf(::accepts)

    /** A photo or PDF from another app. Harpy's own files are refused, so nobody can use this to pull them out of place. */
    private fun sharedReceipt(intent: Intent): Uri? {
        if (intent.action != Intent.ACTION_SEND) return null
        return IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            ?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT && it.authority?.substringAfterLast('@')?.startsWith(packageName) == false }
    }

    companion object {
        const val EXTRA_ROUTE = "route"

        /** Other apps can start this activity, so only the routes our notifications and widget use are accepted. */
        internal fun accepts(route: String) = route.matches(Regex("money|calendar|editBooking/0|(booking|invoice|packing|harp|conversation)/\\d{1,18}"))

        /** For taps outside the app. The route is also the action, because Android treats intents that differ only in their extras as the same one. */
        fun openAt(context: Context, route: String): PendingIntent = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).setAction(route).putExtra(EXTRA_ROUTE, route).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

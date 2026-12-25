package app.harpy

import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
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
import androidx.lifecycle.lifecycleScope
import app.harpy.feature.lock.Locked
import app.harpy.feature.welcome.Welcome
import app.harpy.ui.HarpyRoot
import app.harpy.platform.Shortcuts
import app.harpy.ui.HarpyTheme
import app.harpy.ui.LightStatusBarIcons
import app.harpy.ui.Routes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel: HarpyViewModel by viewModels()
    private val lock get() = (application as HarpyApp).lock
    private var openRoute by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) openRoute = routeFrom(intent)
        if (savedInstanceState == null) lifecycleScope.launch(Dispatchers.IO) { Shortcuts.set(applicationContext) }
        lifecycleScope.launch { lock.settings.map { it != null }.distinctUntilChanged().collect(::hideFromRecents) }
        setContent {
            val data by viewModel.data.collectAsStateWithLifecycle()
            LaunchedEffect(data != null) {
                val loaded = data ?: return@LaunchedEffect
                if (savedInstanceState == null && openRoute == null && Welcome.isNeeded(this@MainActivity, loaded)) openRoute = Routes.WELCOME
            }
            HarpyTheme {
                val loaded = data
                // Until the records arrive, the opening screen shows through, and it is dark green in both themes.
                if (loaded == null) LightStatusBarIcons() else Locked(onPinRemoved = { viewModel.say("Your Harpy PIN is off. You can set a new one in Settings.") }) { HarpyRoot(loaded, viewModel, openRoute, onRouteOpened = { if (openRoute == it) openRoute = null }) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        lock.returned()
        (application as HarpyApp).sync.opened()
    }

    override fun onStop() {
        super.onStop()
        // Turning the phone on its side isn't leaving.
        if (isChangingConfigurations) return
        lock.left()
        (application as HarpyApp).sync.left()
    }

    /** With an app lock, the list of recent apps mustn't show the last screen. Before Android 13 that also stops screenshots. */
    private fun hideFromRecents(hide: Boolean) {
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!hide)
        else window.setFlags(if (hide) WindowManager.LayoutParams.FLAG_SECURE else 0, WindowManager.LayoutParams.FLAG_SECURE)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openRoute = routeFrom(intent)
    }

    private fun routeFrom(intent: Intent): String? =
        sharedReceipt(intent)?.let { Routes.editExpense(shared = it) } ?: joinLink(intent) ?: intent.getStringExtra(EXTRA_ROUTE)?.takeIf(::accepts)

    /** The website's button for connecting this phone: harpy://join/address/code. The screen asks before anything happens. */
    private fun joinLink(intent: Intent): String? {
        val link = intent.data?.takeIf { intent.action == Intent.ACTION_VIEW && it.scheme == "harpy" && it.host == "join" } ?: return null
        val (address, code) = link.pathSegments.takeIf { it.size == 2 } ?: return Routes.SYNC
        return Routes.joinSync(address, code)
    }

    /** A photo or PDF from another app. Harpy's own files are refused, so nobody can use this to pull them out of place. */
    private fun sharedReceipt(intent: Intent): Uri? {
        if (intent.action != Intent.ACTION_SEND) return null
        return IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            ?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT && it.authority?.substringAfterLast('@')?.startsWith(packageName) == false }
    }

    companion object {
        const val EXTRA_ROUTE = "route"

        /** Other apps can start this activity, so only the routes that our notifications, widget and shortcuts use are accepted. */
        internal fun accepts(route: String) = route in Shortcuts.ROUTES || route.matches(Regex("money|calendar|(booking|invoice|packing|harp|conversation)/\\d{1,18}"))

        /** For taps outside the app. The route is also the action, because Android treats intents that differ only in their extras as the same one. */
        fun intentFor(context: Context, route: String): Intent =
            Intent(context, MainActivity::class.java).setAction(route).putExtra(EXTRA_ROUTE, route).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        fun openAt(context: Context, route: String): PendingIntent =
            PendingIntent.getActivity(context, 0, intentFor(context, route), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}

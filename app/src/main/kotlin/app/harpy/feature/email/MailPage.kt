package app.harpy.feature.email

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.Screen
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.safety.Cleaner
import org.jsoup.safety.Safelist

/** What an email's own layout may use: nothing that runs, loads by itself, or asks for anything. */
private val ALLOWED = Safelist.relaxed()
    .addTags("center", "font", "style", "hr", "s", "address", "big", "header", "footer", "section", "article", "main")
    .addAttributes(":all", "style", "class", "align", "valign", "width", "height", "bgcolor", "color", "dir")
    .addAttributes("table", "border", "cellpadding", "cellspacing").addAttributes("font", "face", "size")
    .addProtocols("img", "src", "data").addProtocols("a", "href", "tel")
    .preserveRelativeLinks(false)

/** An email ready for a WebView. [pictures] is whether the harpist asked for the ones on the internet. */
fun safePage(html: String, pictures: Boolean): String {
    val clean = Cleaner(ALLOWED).clean(Jsoup.parse(html))
    clean.outputSettings(Document.OutputSettings().prettyPrint(false))
    clean.select("img:not([src])").remove()
    // The second lock on the same door: even if something got past the list above, the page may not run or fetch it.
    val rules = "default-src 'none'; style-src 'unsafe-inline'; img-src data:${if (pictures) " https:" else ""}; form-action 'none'; base-uri 'none'"
    clean.head().prepend("<meta http-equiv=\"Content-Security-Policy\" content=\"$rules\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><style>body{margin:12px;overflow-wrap:break-word}img{max-width:100%;height:auto}</style>")
    return clean.outerHtml()
}

fun hasRemotePictures(html: String): Boolean = Jsoup.parse(html).select("img[src]").any { isWebLink(it.attr("src")) }

/** An email the way its sender laid it out, on white, because that is what they designed it for. */
@Composable
fun HarpyScope.EmailPageScreen(emailId: Long) {
    val mail = mailbox()
    val state by mail.state.collectAsState()
    val html by produceState<String?>(null, emailId) { value = mail.texts(listOf(emailId))[emailId]?.html }
    val context = LocalContext.current
    var pictures by rememberSaveable { mutableStateOf(false) }
    var link by rememberSaveable { mutableStateOf<String?>(null) }
    Screen(state.messages.firstOrNull { it.id == emailId }?.subject?.ifBlank { null } ?: "Email", ::back) { padding ->
        val source = html ?: return@Screen
        // Rare, but Android has none while it is being updated, and some phones let people turn it off.
        if (WebView.getCurrentWebViewPackage() == null) {
            Text("This phone can't show the original layout at the moment. Go back to read the words.", Modifier.padding(padding).padding(16.dp), style = MaterialTheme.typography.bodyLarge)
            return@Screen
        }
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (!pictures && remember(source) { hasRemotePictures(source) }) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text("Pictures are hidden, because loading them can tell the sender you've opened this.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { pictures = true }) { Text("Show pictures") }
                }
            }
            val page = remember(source, pictures) { safePage(source, pictures) }
            AndroidView(
                // Without the clip its white background covers what is above it.
                factory = { quietWebView(it) { address -> link = address } }, Modifier.fillMaxSize().clipToBounds(),
                update = {
                    if (it.tag != page) {
                        it.tag = page
                        it.settings.blockNetworkLoads = !pictures
                        it.loadDataWithBaseURL(null, page, "text/html", "utf-8", null)
                    }
                },
                onRelease = { it.destroy() },
            )
        }
    }
    link?.let { address ->
        // What a link says and where it goes can be different, so show where it goes.
        ConfirmDialog("Open this link?", address.take(300), "Open", { link = null; context.openWebLink(address) }, { link = null })
    }
}

/** A web view that can show a page and do nothing else. */
@SuppressLint("ClickableViewAccessibility")
private fun quietWebView(context: Context, onLink: (String) -> Unit) = WebView(context).apply {
    CookieManager.getInstance().setAcceptCookie(false)
    setBackgroundColor(Color.WHITE)
    settings.apply {
        javaScriptEnabled = false
        blockNetworkLoads = true
        allowFileAccess = false
        allowContentAccess = false
        cacheMode = WebSettings.LOAD_NO_CACHE
        setGeolocationEnabled(false)
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        builtInZoomControls = true
        displayZoomControls = false
        useWideViewPort = true
        loadWithOverviewMode = true
    }
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (isWebLink(request.url.toString())) onLink(request.url.toString())
            return true
        }
    }
}

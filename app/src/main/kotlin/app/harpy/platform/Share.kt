package app.harpy.platform

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import app.harpy.MainActivity
import java.io.File

/** An empty folder for a file about to be shared. Earlier shared files are cleared on app start. */
fun Context.newShareFile(name: String): File {
    val dir = File(cacheDir, "shared/${System.nanoTime()}").apply { mkdirs() }
    return File(dir, name.replace(Regex("[^A-Za-z0-9 ._-]"), "_"))
}

fun Context.clearSharedFiles() {
    File(cacheDir, "shared").deleteRecursively()
}

fun Context.contentUri(file: File): Uri = FileProvider.getUriForFile(this, "$packageName.files", file)

/** [text] is a message to go with the file, for apps that can use one. */
fun Context.shareFile(file: File, mimeType: String, subject: String, emailTo: String = "", text: String = "") {
    val uri = contentUri(file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, subject)
        if (emailTo.isNotBlank()) putExtra(Intent.EXTRA_EMAIL, arrayOf(emailTo))
        if (text.isNotBlank()) putExtra(Intent.EXTRA_TEXT, text)
        clipData = ClipData.newRawUri(null, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    // Harpy takes shared receipts, and would otherwise offer to save the harpist's own invoice as an expense.
    open(Intent.createChooser(send, subject).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(this, MainActivity::class.java))))
}

fun Context.shareText(text: String, subject: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).putExtra(Intent.EXTRA_SUBJECT, subject)
    open(Intent.createChooser(send, subject))
}

fun Context.dial(phone: String) = open(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone, null)))

fun Context.email(address: String, subject: String = "", text: String = "") {
    val parts = listOf("subject" to subject, "body" to text).filter { it.second.isNotBlank() }.joinToString("&") { "${it.first}=${Uri.encode(it.second)}" }
    open(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${Uri.encode(address, "@,")}" + if (parts.isEmpty()) "" else "?$parts")))
}

fun Context.textMessage(phone: String, text: String = "") =
    open(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", phone, null)).apply { if (text.isNotBlank()) putExtra("sms_body", text) }, "No app on this phone can send texts")

fun Context.directionsTo(place: String) = open(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(place)}")))

/** Shows a place that was picked from Google Maps, as Google's own list calls it by [id]. */
fun Context.placeOnMap(name: String, id: String) = open(
    Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/search/").buildUpon().appendQueryParameter("api", "1").appendQueryParameter("query", name).appendQueryParameter("query_place_id", id).build()),
)

/** Shows how far it is to drive. Google Maps opens, or its website, and works out "Home" from where the phone is. */
fun Context.routeBetween(from: String, to: String) = open(Intent(Intent.ACTION_VIEW, routeLink(from, to)))

internal fun routeLink(from: String, to: String): Uri = Uri.parse("https://www.google.com/maps/dir/").buildUpon().appendQueryParameter("api", "1").apply {
    if (from.isNotBlank() && !from.trim().equals("home", ignoreCase = true)) appendQueryParameter("origin", from.trim())
}.appendQueryParameter("destination", to.trim()).appendQueryParameter("travelmode", "driving").build()

private fun Context.open(intent: Intent, otherwise: String = "No app on this phone can open that") {
    try {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, otherwise, Toast.LENGTH_LONG).show()
    }
}

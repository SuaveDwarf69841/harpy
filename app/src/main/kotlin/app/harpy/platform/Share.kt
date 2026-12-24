package app.harpy.platform

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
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
    open(Intent.createChooser(send, subject))
}

fun Context.shareText(text: String, subject: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).putExtra(Intent.EXTRA_SUBJECT, subject)
    open(Intent.createChooser(send, subject))
}

fun Context.dial(phone: String) = open(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone, null)))

fun Context.email(address: String) = open(Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", address, null)))

fun Context.directionsTo(place: String) = open(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(place)}")))

private fun Context.open(intent: Intent) {
    try {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "No app on this phone can open that", Toast.LENGTH_LONG).show()
    }
}

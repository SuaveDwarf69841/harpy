package app.harpy.platform

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import app.harpy.MainActivity
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Where recordings live. Demo.file holds a file name inside this folder, which says nothing about the song. */
object DemoFiles {
    /** A recording that was copied in, and what it was called where it came from. */
    data class Added(val file: String, val name: String)

    fun dir(context: Context): File = File(context.filesDir, "demos").apply { mkdirs() }
    fun file(context: Context, name: String): File = File(dir(context), name)

    /** Keeps a copy of the recording at [source], or returns null when it isn't one or can't be read. */
    suspend fun import(context: Context, source: Uri): Added? = withContext(Dispatchers.IO) {
        val name = displayName(context, source)
        val type = context.contentResolver.getType(source).orEmpty()
        val ending = name.substringAfterLast('.', "").lowercase().takeIf { it.length in 2..4 && it.all(Char::isLetterOrDigit) } ?: MimeTypeMap.getSingleton().getExtensionFromMimeType(type) ?: "mp3"
        if (type.isNotEmpty() && !type.startsWith("audio/") && type != "application/ogg" && type != "application/octet-stream") return@withContext null
        val target = file(context, "demo-${UUID.randomUUID()}.$ending")
        var whole = false
        try {
            context.contentResolver.openInputStream(source)?.use { from -> target.outputStream().use { from.copyTo(it) } }
            whole = target.length() > 0
        } catch (_: IOException) {
        } catch (_: SecurityException) {
        } finally {
            if (!whole) target.delete()
        }
        if (whole) Added(target.name, name.substringBeforeLast('.').replace('_', ' ').trim()) else null
    }

    private fun displayName(context: Context, source: Uri): String = try {
        context.contentResolver.query(source, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (_: RuntimeException) { null } ?: source.lastPathSegment.orEmpty().substringAfterLast('/')

    /** Copies under the names of the songs, because the musicians will see them. */
    suspend fun named(context: Context, demos: List<Pair<String, String>>): List<File> = withContext(Dispatchers.IO) {
        demos.filter { (_, file) -> file(context, file).exists() }.map { (title, file) ->
            context.newShareFile("${title.ifBlank { "Demo" }}.${file.substringAfterLast('.')}").also { file(context, file).copyTo(it, overwrite = true) }
        }
    }
}

/** Plays a recording in whichever app the phone plays music with. */
fun Context.playAudio(file: File) {
    val open = Intent(Intent.ACTION_VIEW).setDataAndType(contentUri(file), "audio/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        startActivity(open)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "No app on this phone can play that", Toast.LENGTH_LONG).show()
    }
}

/** Sends several files in one message, or only the words when there are no files. */
fun Context.shareFiles(files: List<File>, mimeType: String, subject: String, text: String, emailTo: List<String> = emptyList()) {
    if (files.isEmpty() && emailTo.isEmpty()) return shareText(text, subject)
    val uris = ArrayList(files.map(::contentUri))
    val send = Intent(if (uris.isEmpty()) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
        type = if (uris.isEmpty()) "text/plain" else mimeType
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, text)
        if (emailTo.isNotEmpty()) putExtra(Intent.EXTRA_EMAIL, emailTo.toTypedArray())
        if (uris.isNotEmpty()) {
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            clipData = ClipData.newRawUri(null, uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    val choose = Intent.createChooser(send, subject).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(this, MainActivity::class.java)))
    startActivity(choose.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

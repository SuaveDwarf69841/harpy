package app.harpy.feature.backup

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import org.robolectric.Robolectric
import java.io.File
import java.io.FileNotFoundException

/** Stands in for Google Drive, or any other app that keeps files. */
class OtherApp : ContentProvider() {
    lateinit var folder: File
    var offline = false
    var canClearFirst = true
    var writes = 0

    fun uri(name: String): Uri = Uri.parse("content://$AUTHORITY/document/$name")
    fun file(name: String) = File(folder, name)

    override fun onCreate(): Boolean = true
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (offline) throw FileNotFoundException("offline")
        if (mode == "wt" && !canClearFirst) throw UnsupportedOperationException(mode)
        if ("w" in mode) writes++
        // Like some real apps, a plain "w" leaves the end of a longer old file in place.
        val how = if (mode == "w") ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE else ParcelFileDescriptor.parseMode(mode)
        return ParcelFileDescriptor.open(file(uri.lastPathSegment!!), how)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor =
        MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply { file(uri.lastPathSegment!!).let { addRow(arrayOf(it.name, it.length())) } }

    override fun getType(uri: Uri) = "application/octet-stream"
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        const val AUTHORITY = "com.google.android.apps.docs.storage"
        fun start(folder: File, authority: String = AUTHORITY): OtherApp = Robolectric.buildContentProvider(OtherApp::class.java).create(authority).get().also { it.folder = folder }
    }
}

package app.harpy.feature.music

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.harpy.data.Sheet
import app.harpy.data.Song
import app.harpy.platform.SheetFiles
import app.harpy.platform.SheetPages
import app.harpy.platform.contentUri
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.SectionTitle

/** The files the song is played from, and the ways to add more. */
@Composable
fun HarpyScope.SheetSection(song: Song) {
    val context = LocalContext.current.applicationContext
    val sheets = data.sheetsFor(song.id)
    var adding by remember { mutableStateOf(false) }
    var problem by rememberSaveable { mutableStateOf("") }
    var removing by rememberSaveable { mutableStateOf<Long?>(null) }

    fun add(sources: List<Uri>, temporary: String? = null) {
        if (sources.isEmpty()) return
        adding = true
        problem = ""
        write(then = { failed: List<SheetFiles.Failed> ->
            adding = false
            problem = failed.distinct().joinToString("\n") { it.message }
        }) {
            // Added one by one, so a long batch isn't lost to one bad file.
            val results = sources.map { source ->
                SheetFiles.import(context, source).also { if (it is SheetFiles.Added) music().addSheets(song.id, listOf(Sheet(songId = song.id, file = it.file, pages = it.pages))) }
            }
            if (temporary != null) SheetFiles.delete(context, listOf(temporary))
            results.filterIsInstance<SheetFiles.Failed>()
        }
    }

    SectionTitle("Sheet music")
    if (sheets.isEmpty()) {
        Text(
            "Add a PDF or photos of the pages, then play from this phone or tablet. No internet needed.",
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        val pages = remember { SheetPages(context) }
        DisposableEffect(pages) { onDispose { pages.close() } }
        val before = sheets.runningFold(0) { total, sheet -> total + sheet.pages }
        sheets.forEachIndexed { i, sheet ->
            SheetRow(
                sheet, pages, first = before[i] + 1, canMoveUp = i > 0, canMoveDown = i < sheets.lastIndex,
                onMove = { step -> val ids = sheets.map { it.id }.moved(i, i + step); write { music().reorderSheets(ids) } },
                onRemove = { removing = sheet.id },
            )
        }
    }
    if (adding) LinearProgressIndicator(Modifier.fillMaxWidth())
    AddSheets(enabled = !adding, onPicked = ::add, onProblem = { problem = it })
    if (problem.isNotBlank()) Text(problem, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)

    sheets.firstOrNull { it.id == removing }?.let { sheet ->
        ConfirmDialog(
            title = "Remove this sheet music?", text = "It will be deleted from Harpy, with anything you pencilled on it. Your original file isn't touched.",
            confirm = "Remove", onDismiss = { removing = null },
            onConfirm = { removing = null; write { music().delete(sheet); SheetFiles.delete(context, listOf(sheet.file)) } },
        )
    }
}

@Composable
private fun SheetRow(sheet: Sheet, pages: SheetPages, first: Int, canMoveUp: Boolean, canMoveDown: Boolean, onMove: (Int) -> Unit, onRemove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Card(
        Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(Modifier.padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Thumbnail(sheet, pages)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(if (sheet.pages == 1) "Page $first" else "Pages $first to ${first + sheet.pages - 1}", style = MaterialTheme.typography.titleSmall)
                Text(if (SheetFiles.isPdf(sheet.file)) "PDF" else "Photo", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Move or remove") }
                DropdownMenu(menu, onDismissRequest = { menu = false }) {
                    if (canMoveUp) DropdownMenuItem({ Text("Move up") }, onClick = { menu = false; onMove(-1) })
                    if (canMoveDown) DropdownMenuItem({ Text("Move down") }, onClick = { menu = false; onMove(1) })
                    DropdownMenuItem({ Text("Remove") }, onClick = { menu = false; onRemove() })
                }
            }
        }
    }
}

@Composable
private fun Thumbnail(sheet: Sheet, pages: SheetPages) {
    val side = with(LocalDensity.current) { 72.dp.roundToPx() }
    val picture by produceState<ImageBitmap?>(null, sheet.file) { value = pages.load(sheet.file, 0, side, side * 2, trim = false)?.picture?.asImageBitmap() }
    Box(
        Modifier.size(48.dp, 64.dp).clip(MaterialTheme.shapes.extraSmall).background(Color.White)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.extraSmall),
    ) {
        picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter) }
    }
}

/** [onPicked] gets the chosen files, and the name of the camera's own copy to delete afterwards. */
@Composable
private fun AddSheets(enabled: Boolean, onPicked: (List<Uri>, String?) -> Unit, onProblem: (String) -> Unit) {
    val context = LocalContext.current
    // Remembered through a restart, because the camera app can push this one out of memory.
    var cameraFile by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(TakePagePhoto()) { taken ->
        val file = cameraFile
        cameraFile = null
        if (file != null && taken) onPicked(listOf(context.contentUri(SheetFiles.file(context, file))), file)
    }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MOST_PHOTOS)) { onPicked(it, null) }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { onPicked(it, null) }

    fun open(missing: String, launch: () -> Unit) = try { launch() } catch (_: ActivityNotFoundException) { onProblem(missing) }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AddButton("PDF", "Add PDF", Icons.Outlined.PictureAsPdf, enabled, Modifier.weight(1f)) {
            open("No app was found for choosing files.") { files.launch(arrayOf("application/pdf", "image/*")) }
        }
        AddButton("Photos", "Add photos", Icons.Outlined.PhotoLibrary, enabled, Modifier.weight(1f)) {
            open("No photo app was found.") { photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        }
        AddButton("Camera", "Take a photo of a page", Icons.Outlined.PhotoCamera, enabled, Modifier.weight(1f)) {
            open("No camera app was found.") {
                val file = SheetFiles.newPhotoName()
                cameraFile = file
                camera.launch(context.contentUri(SheetFiles.file(context, file)))
            }
        }
    }
}

private const val MOST_PHOTOS = 30

@Composable
private fun AddButton(label: String, description: String, icon: ImageVector, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    FilledTonalButton(onClick, modifier.heightIn(min = 48.dp), enabled, contentPadding = PaddingValues(horizontal = 8.dp)) {
        Icon(icon, description, Modifier.size(20.dp))
        Text(label, Modifier.padding(start = 6.dp), maxLines = 1)
    }
}

/** Lets the camera app write to our private file. Newer Android versions no longer allow this unless it is spelled out. */
private class TakePagePhoto : ActivityResultContracts.TakePicture() {
    override fun createIntent(context: Context, input: Uri): Intent = super.createIntent(context, input).apply {
        clipData = ClipData.newRawUri(null, input)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }
}

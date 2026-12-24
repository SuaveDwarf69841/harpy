package app.harpy.feature.expenses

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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.harpy.platform.Receipts
import app.harpy.platform.contentUri
import app.harpy.ui.QuickAction
import app.harpy.ui.QuickActions

private class ReceiptImage(val picture: ImageBitmap?, val loading: Boolean)

/** The saved photo, or null in [ReceiptImage.picture] while it loads and when it can't be opened. */
@Composable
private fun receiptImage(name: String, shortestSide: Int): State<ReceiptImage> {
    val context = LocalContext.current.applicationContext
    return produceState(ReceiptImage(null, loading = true), name) {
        value = ReceiptImage(null, loading = true)
        value = ReceiptImage(Receipts.load(context, name, shortestSide)?.asImageBitmap(), loading = false)
    }
}

/** Take, choose, look at and remove the receipt called [name]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReceiptPhotoField(name: String?, receipt: ReceiptEditor) {
    val context = LocalContext.current
    // Remembered through a restart, because the camera app can push this one out of memory.
    var cameraFile by rememberSaveable { mutableStateOf<String?>(null) }
    var noCamera by rememberSaveable { mutableStateOf(false) }
    var enlarged by rememberSaveable { mutableStateOf(false) }
    var changing by rememberSaveable { mutableStateOf(false) }

    val camera = rememberLauncherForActivityResult(TakeReceiptPhoto()) { taken ->
        val file = cameraFile
        cameraFile = null
        if (file != null && taken) receipt.add(context.contentUri(Receipts.file(context, file)), cameraFile = file)
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) receipt.add(uri) }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) receipt.add(uri) }

    fun takePhoto() {
        val file = Receipts.newName()
        cameraFile = file
        noCamera = try {
            camera.launch(context.contentUri(Receipts.file(context, file)))
            false
        } catch (_: ActivityNotFoundException) {
            true
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (name != null) {
            val image by receiptImage(name, shortestSide = 900)
            val picture = image.picture
            Box(
                Modifier.fillMaxWidth().height(180.dp).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceVariant)
                    .then(if (picture != null) Modifier.clickable(onClickLabel = "Enlarge receipt") { enlarged = true } else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                if (picture != null) Image(picture, "Receipt photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
                else if (!image.loading) Text("This receipt can't be opened. Add it again if you can.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if ((name == null || changing) && !receipt.adding) {
            QuickActions(
                listOf(
                    QuickAction("Take photo", Icons.Outlined.PhotoCamera) { changing = false; takePhoto() },
                    QuickAction("Choose photo", Icons.Outlined.PhotoLibrary) { changing = false; gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    QuickAction("PDF or file", Icons.Outlined.PictureAsPdf) { changing = false; files.launch(arrayOf("application/pdf", "image/*")) },
                ),
            )
        }
        if (name != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!changing) TextButton({ changing = true }, enabled = !receipt.adding) { Text("Change receipt") }
                TextButton({ changing = false; receipt.remove() }, enabled = !receipt.adding) { Text("Remove") }
            }
        }
        val problem = receipt.error.ifBlank { if (noCamera) "No camera app was found. Choose a photo instead." else "" }
        if (problem.isNotBlank()) Text(problem, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        else if (receipt.note.isNotBlank()) Text(receipt.note, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    }
    if (enlarged && name != null) ReceiptViewer(name) { enlarged = false }
}

@Composable
internal fun IconTextButton(label: String, icon: ImageVector, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    FilledTonalButton(onClick, modifier.heightIn(min = 48.dp), enabled, contentPadding = PaddingValues(horizontal = 10.dp)) {
        Icon(icon, null, Modifier.size(20.dp))
        Text(label, Modifier.padding(start = 6.dp), maxLines = 1)
    }
}

/** Full screen, with pinch to zoom for small print. */
@Composable
private fun ReceiptViewer(name: String, onClose: () -> Unit) {
    val image by receiptImage(name, shortestSide = 1500)
    var zoom by remember { mutableFloatStateOf(1f) }
    var shift by remember { mutableStateOf(Offset.Zero) }
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            image.picture?.let { picture ->
                Image(
                    picture, "Receipt photo, enlarged",
                    Modifier.fillMaxSize()
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, change, _ ->
                                zoom = (zoom * change).coerceIn(1f, 6f)
                                // Never lets the picture be dragged right off the screen.
                                val room = Offset(size.width * (zoom - 1) / 2, size.height * (zoom - 1) / 2)
                                shift = Offset((shift.x + pan.x).coerceIn(-room.x, room.x), (shift.y + pan.y).coerceIn(-room.y, room.y))
                            }
                        }
                        .graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = shift.x; translationY = shift.y },
                )
            }
            FilledTonalIconButton(onClose, Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(8.dp)) { Icon(Icons.Filled.Close, "Close photo") }
        }
    }
}

/** Lets the camera app write to our private file. Newer Android versions no longer allow this unless it is spelled out. */
private class TakeReceiptPhoto : ActivityResultContracts.TakePicture() {
    override fun createIntent(context: Context, input: Uri): Intent = super.createIntent(context, input).apply {
        clipData = ClipData.newRawUri(null, input)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }
}

package app.harpy.feature.paper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Picture
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.harpy.platform.newShareFile
import app.harpy.platform.shareFile
import app.harpy.ui.HarpyScope
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun rememberPages(paper: Paper, logo: Bitmap?): List<Picture> {
    val context = LocalContext.current
    return remember(paper, logo) { context.recordPages(paper, logo) }
}

/** One page, as wide as [modifier] makes it. */
@Composable
fun PageView(page: Picture, description: String, modifier: Modifier = Modifier) {
    Column(
        modifier.aspectRatio(PAPER_WIDTH / PAPER_HEIGHT.toFloat()).background(Color.White).clipToBounds()
            .semantics { contentDescription = description }
            .drawBehind {
                drawIntoCanvas {
                    val canvas = it.nativeCanvas
                    canvas.save()
                    canvas.scale(size.width / PAPER_WIDTH, size.width / PAPER_WIDTH)
                    canvas.drawPicture(page)
                    canvas.restore()
                }
            },
    ) {}
}

/** What the client will get, before it is sent. */
@Composable
fun HarpyScope.PaperScreen(title: String, paper: Paper, send: String, onSend: () -> Unit) {
    var large by rememberSaveable { mutableStateOf(false) }
    val pages = rememberPages(paper, rememberLogo(data.branding.logoFile))
    Screen(
        title, ::back,
        actions = {
            IconButton(onClick = { go(Routes.BRANDING) }) { Icon(Icons.Outlined.Palette, "Change the look") }
            IconButton(onClick = { large = !large }) { Icon(if (large) Icons.Outlined.ZoomOut else Icons.Outlined.ZoomIn, if (large) "Zoom out" else "Zoom in") }
        },
        bottomBar = { SaveBar(send, onSend) },
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
            val across = (maxWidth - 24.dp) * if (large) 2f else 1f
            Column(
                Modifier.verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                pages.forEachIndexed { i, page ->
                    PageView(
                        page, "Page ${i + 1} of ${pages.size}, ${listOf(paper.title, paper.number).filled().joinToString(" ")}",
                        Modifier.width(across).border(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    )
                }
            }
        }
    }
}

/** Makes the PDF and hands it to the person's choice of app, with [message] already written. */
suspend fun Context.sendPaper(paper: Paper, logoFile: String?, email: String, message: String) {
    shareFile(printPaper(paper, logoFile), "application/pdf", paper.subject, email, message)
}

/** The PDF by itself, in a folder that is cleared the next time Harpy starts. */
suspend fun Context.printPaper(paper: Paper, logoFile: String?): File {
    val logo = Logo.load(this, logoFile)
    return withContext(Dispatchers.IO) { newShareFile(paper.fileName).also { writePdf(paper, logo, it) } }
}

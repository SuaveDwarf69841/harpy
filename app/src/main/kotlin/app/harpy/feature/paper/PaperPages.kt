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
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import app.harpy.ui.ChoiceChips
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

/**
 * What the client will get, before it is sent: the words at a size to read, or the pages of the PDF
 * just as they print. [toFix] is something that still has to be filled in.
 */
@Composable
fun HarpyScope.PaperScreen(
    title: String,
    paper: Paper,
    send: String,
    onSend: () -> Unit,
    onBack: () -> Unit = ::back,
    startAsPages: Boolean = true,
    toFix: String = "",
    actions: @Composable RowScope.() -> Unit = { IconButton(onClick = { go(Routes.BRANDING) }) { Icon(Icons.Outlined.Palette, "Change the look") } },
) {
    var asPages by rememberSaveable { mutableStateOf(startAsPages) }
    var large by rememberSaveable { mutableStateOf(false) }
    val logo = rememberLogo(data.branding.logoFile)
    Screen(
        title, onBack,
        actions = {
            if (asPages) IconButton(onClick = { large = !large }) { Icon(if (large) Icons.Outlined.ZoomOut else Icons.Outlined.ZoomIn, if (large) "Zoom out" else "Zoom in") }
            actions()
        },
        bottomBar = { SaveBar(send, onSend) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            ChoiceChips(asPages, listOf(false, true), { if (it) "PDF page" else "Easy to read" }, { asPages = it }, Modifier.padding(horizontal = 16.dp))
            if (toFix.isNotEmpty()) Text("Before you can save: ${toFix.replaceFirstChar(Char::lowercase)}.", Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp), style = MaterialTheme.typography.bodyMedium)
            BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest), Alignment.TopCenter) {
                val across = (maxWidth - 24.dp) * if (large) 2f else 1f
                if (!asPages) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        PaperSheet(paper, logo, Modifier.widthIn(max = 560.dp))
                    }
                } else Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val pages = rememberPages(paper, logo)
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

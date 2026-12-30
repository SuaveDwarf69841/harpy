package app.harpy.feature.paper

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.harpy.data.PaperStyle
import app.harpy.ui.FactRow

private val SIDE = 18.dp

/**
 * The same words as the PDF at a size that can be read on a phone, on a white sheet in the business's
 * own colours and layout. [PageView] shows the page exactly as it prints, which on a phone means
 * zooming in to read it.
 */
@Composable
fun PaperSheet(paper: Paper, logo: Bitmap?, modifier: Modifier = Modifier, onClickLabel: String = "", onClick: (() -> Unit)? = null) {
    val edge = MaterialTheme.colorScheme.outlineVariant
    MaterialTheme(PAPER_COLOURS) {
        Surface(modifier.fillMaxWidth(), MaterialTheme.shapes.small, border = BorderStroke(1.dp, edge)) {
            Column(if (onClick == null) Modifier else Modifier.clickable(onClickLabel = onClickLabel, onClick = onClick)) {
                when (paper.brand.style) {
                    PaperStyle.CLASSIC -> ClassicTop(paper, logo)
                    PaperStyle.BAND -> BandTop(paper, logo)
                    PaperStyle.CENTRED -> CentredTop(paper, logo)
                    PaperStyle.STRINGS -> StringsTop(paper, logo)
                }
                Column(Modifier.padding(start = SIDE, end = SIDE, bottom = 22.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    ForWhom(paper)
                    if (paper.occasion.isNotEmpty()) Text(paper.occasion, style = MaterialTheme.typography.bodyLarge)
                    Facts(paper.work)
                    if (paper.rows.isNotEmpty()) Rows(paper)
                    if (paper.totals.isNotEmpty()) Totals(paper)
                    paper.sections.forEach { Section(it, paper.accent) }
                    paper.signatures.forEach { Signed(it, paper.accent) }
                }
            }
        }
    }
}

/** Paper is white whatever the phone's theme. */
private val PAPER_COLOURS = lightColorScheme(
    surface = Color.White, onSurface = Color(PAPER_INK), onSurfaceVariant = Color(PAPER_FAINT), outlineVariant = Color(PAPER_LINE),
)

private val Paper.accent: Color get() = Color(brand.colour)

// The top of the sheet, in each of the four layouts of [PaperPrinter]

@Composable
private fun Top(modifier: Modifier = Modifier, align: Alignment.Horizontal = Alignment.Start, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().padding(horizontal = SIDE, vertical = 18.dp), horizontalAlignment = align, content = content)

@Composable
private fun Title(paper: Paper, modifier: Modifier = Modifier) =
    Text(paper.title, modifier, color = paper.accent, style = MaterialTheme.typography.headlineMedium.copy(fontFamily = MaterialTheme.typography.bodyLarge.fontFamily, fontWeight = FontWeight.Bold))

@Composable
private fun Details(paper: Paper) = paper.brand.details.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }

@Composable
private fun LogoPicture(logo: Bitmap?, tallest: Dp, modifier: Modifier = Modifier) {
    if (logo == null) return
    val picture = remember(logo) { logo.asImageBitmap() }
    Image(picture, null, modifier.heightIn(max = tallest).widthIn(max = 200.dp).aspectRatio(logo.width / logo.height.toFloat(), matchHeightConstraintsFirst = logo.height > logo.width / 3), contentScale = ContentScale.Fit)
}

@Composable
private fun ClassicTop(paper: Paper, logo: Bitmap?) = Top {
    Title(paper, Modifier.padding(bottom = 12.dp))
    LogoPicture(logo, 64.dp, Modifier.padding(bottom = 8.dp))
    if (paper.brand.name.isNotEmpty()) Text(paper.brand.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    if (paper.brand.tagline.isNotEmpty()) Text(paper.brand.tagline, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Details(paper)
}

@Composable
private fun BandTop(paper: Paper, logo: Bitmap?) = Column(Modifier.padding(bottom = 18.dp)) {
    Top(Modifier.background(paper.accent)) {
        // Logos often have a white background, so give every logo a white plate to sit on.
        if (logo != null) Box(Modifier.padding(bottom = 10.dp).background(Color.White, RoundedCornerShape(8.dp)).padding(6.dp)) { LogoPicture(logo, 54.dp) }
        if (paper.brand.name.isNotEmpty()) Text(paper.brand.name, style = MaterialTheme.typography.headlineSmall.copy(fontFamily = MaterialTheme.typography.bodyLarge.fontFamily, fontWeight = FontWeight.Bold), color = Color.White)
        if (paper.brand.tagline.isNotEmpty()) Text(paper.brand.tagline, style = MaterialTheme.typography.bodyMedium, color = Color(mix(android.graphics.Color.WHITE, paper.brand.colour, 0.88f)))
        Text(paper.title, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = Color.White)
    }
    if (paper.brand.details.isNotEmpty()) Column(Modifier.padding(start = SIDE, end = SIDE, top = 18.dp)) {
        SmallHeading("From", paper.accent)
        Details(paper)
    }
}

@Composable
private fun CentredTop(paper: Paper, logo: Bitmap?) = Top(align = Alignment.CenterHorizontally) {
    LogoPicture(logo, 76.dp, Modifier.padding(bottom = 8.dp))
    if (paper.brand.name.isNotEmpty()) Text(paper.brand.name, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = paper.accent, textAlign = TextAlign.Center)
    if (paper.brand.tagline.isNotEmpty()) {
        Text(paper.brand.tagline, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium, fontStyle = FontStyle.Italic), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
    paper.brand.details.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center) }
    val accent = paper.accent
    Box(Modifier.fillMaxWidth().padding(vertical = 14.dp).heightIn(min = 18.dp).drawBehind { threeStrings(accent) })
    Text(paper.title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
}

/** A line across with three harp strings in the middle, the middle one longest. */
private fun DrawScope.threeStrings(accent: Color) {
    val y = size.height / 2
    val gap = 14.dp.toPx()
    val thick = 1.dp.toPx()
    drawLine(accent, Offset(0f, y), Offset(center.x - gap, y), thick)
    drawLine(accent, Offset(center.x + gap, y), Offset(size.width, y), thick)
    listOf(-5 to 6, 0 to 9, 5 to 6).forEach { (dx, reach) ->
        val x = center.x + dx.dp.toPx()
        drawLine(accent, Offset(x, y - reach.dp.toPx()), Offset(x, y + reach.dp.toPx()), thick)
    }
}

@Composable
private fun StringsTop(paper: Paper, logo: Bitmap?) {
    val colour = paper.brand.colour
    Column {
        val blank = logo == null && (paper.brand.details + paper.brand.name + paper.brand.tagline).filled().isEmpty()
        if (!blank) Row(Modifier.fillMaxWidth().background(Color(mix(colour, android.graphics.Color.WHITE, 0.09f))).clipToBounds().drawBehind { harpStrings(colour) }) {
            Column(Modifier.padding(start = SIDE, end = STRINGS_WIDTH + 12.dp, top = 18.dp, bottom = 18.dp)) {
                LogoPicture(logo, 76.dp, Modifier.padding(bottom = 8.dp))
                if (paper.brand.name.isNotEmpty()) Text(paper.brand.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = paper.accent)
                if (paper.brand.tagline.isNotEmpty()) Text(paper.brand.tagline, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Details(paper)
            }
        }
        Title(paper, Modifier.padding(start = SIDE, end = SIDE, top = 16.dp, bottom = 12.dp))
    }
}

private val STRINGS_WIDTH = 74.dp

/** The strings of the printed page's side column, hung down the end of the tinted part. */
private fun DrawScope.harpStrings(colour: Int) {
    val count = 9
    val gap = STRINGS_WIDTH.toPx() / count
    repeat(count) { i ->
        val marked = i % 7 == 1 || i % 7 == 4
        val x = size.width - 10.dp.toPx() - gap * (count - 1 - i)
        drawLine(Color(mix(colour, android.graphics.Color.WHITE, if (marked) 0.75f else 0.28f)), Offset(x, size.height * (0.12f + 0.07f * i)), Offset(x, size.height), (2.4f - 0.15f * i).dp.toPx())
    }
}

// The rest of it

@Composable
private fun SmallHeading(text: String, accent: Color) = Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = accent)

@Composable
private fun ForWhom(paper: Paper) {
    if (paper.client.isNotEmpty()) Column {
        SmallHeading("For", paper.accent)
        paper.client.forEachIndexed { i, line ->
            Text(line, style = if (i == 0) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium, color = if (i == 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Facts(paper.numbered())
}

@Composable
private fun Facts(facts: List<PaperFact>) {
    if (facts.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { facts.forEach { FactRow(it.label, it.value) } }
}

@Composable
private fun Rows(paper: Paper) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    HorizontalDivider()
    paper.rows.forEach { row ->
        FactRow(row.description + if (row.quantity == "1") "" else "\n${row.quantity} × ${row.each}", row.amount, labelColor = MaterialTheme.colorScheme.onSurface)
        HorizontalDivider()
    }
}

@Composable
private fun Totals(paper: Paper) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    val last = paper.totals.indexOfLast { it.strong }
    paper.totals.forEachIndexed { i, fact ->
        // The amount that matters most is picked out in colour.
        if (i == last && paper.brand.style == PaperStyle.BAND) {
            Surface(shape = RoundedCornerShape(6.dp), color = paper.accent, contentColor = Color.White) {
                Box(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) { FactRow(fact.label, fact.value, strong = true) }
            }
        } else {
            FactRow(fact.label, fact.value, fact.strong, valueColor = if (i == last) paper.accent else Color.Unspecified)
        }
    }
}

@Composable
private fun Section(section: PaperSection, accent: Color) {
    if (section.heading.isEmpty()) {
        Text(section.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(section.heading, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = accent)
        Text(section.text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Signed(signed: PaperSignature, accent: Color) = Column(Modifier.widthIn(max = 320.dp).fillMaxWidth()) {
    SmallHeading(signed.role, accent)
    Box(
        Modifier.fillMaxWidth().aspectRatio(Signature.WIDTH / Signature.HEIGHT.toFloat()).drawBehind {
            drawIntoCanvas { it.nativeCanvas.drawSignature(signed.signature, 0f, 0f, size.width, PAPER_INK) }
        },
    )
    HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(signed.name.ifBlank { "Name:" }, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyLarge)
    if (signed.note.isNotBlank()) Text(signed.note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

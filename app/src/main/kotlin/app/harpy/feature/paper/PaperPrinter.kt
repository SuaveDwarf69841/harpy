package app.harpy.feature.paper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Picture
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import app.harpy.R
import app.harpy.data.PaperStyle
import java.io.File

/** A4 in points, 72 to the inch. */
const val PAPER_WIDTH = 595
const val PAPER_HEIGHT = 842

private const val MARGIN = 48f
private const val BOTTOM = PAPER_HEIGHT - 56f
private const val EDGE = PAPER_WIDTH - MARGIN
private const val SIDEBAR = 158f
private const val SIDEBAR_PAD = 22f

/**
 * Text is laid out this many times too big and drawn that much smaller. Android 9 rounds the width
 * of each word to a whole unit, and at one unit to the point that leaves uneven gaps between words.
 */
private const val FINE = 8f

internal const val PAPER_INK = 0xFF17212B.toInt()
internal const val PAPER_FAINT = 0xFF4B5865.toInt()
internal const val PAPER_LINE = 0xFFCBD3DB.toInt()

/**
 * Lays a [Paper] out on A4 pages in the chosen [PaperStyle], starting a new page when one is full.
 * [nextPage] ends the page before and gives the canvas for the next, so the same drawing goes to a
 * PDF or to the screen.
 */
class PaperPrinter(context: Context, private val paper: Paper, private val logo: Bitmap?, private val nextPage: () -> Canvas) {
    private val brand = paper.brand
    private val style = brand.style
    private val accent = brand.colour
    private val tint = mix(accent, Color.WHITE, 0.09f)

    private val sans: Typeface = context.resources.getFont(R.font.alegreya_sans_regular)
    private val sansBold: Typeface = context.resources.getFont(R.font.alegreya_sans_bold)
    private val serif: Typeface = context.resources.getFont(R.font.alegreya_bold)
    private val serifItalic: Typeface = context.resources.getFont(R.font.alegreya_medium_italic)

    private val body = paint(11.5f)
    private val faint = paint(11.5f, color = PAPER_FAINT)
    private val small = paint(10f, color = PAPER_FAINT)
    private val label = paint(10f, sansBold, accent)
    private val strong = paint(if (style == PaperStyle.CENTRED) 13f else 12f, if (style == PaperStyle.CENTRED) serif else sansBold, accent)
    private val name = paint(15f, sansBold)
    private val total = paint(14f, sansBold)
    private val title = paint(27f, sansBold, accent)
    private val rule = Paint().apply { color = PAPER_LINE; strokeWidth = 0.8f }

    /** The edges of the part of the page that text runs in. */
    private val left = if (style == PaperStyle.STRINGS) SIDEBAR + 26f else MARGIN
    private val right = if (style == PaperStyle.STRINGS) PAPER_WIDTH - 40f else EDGE
    private val width = right - left

    private val amountWidth = if (style == PaperStyle.STRINGS) 70f else 80f
    private val quantityWidth = if (style == PaperStyle.STRINGS) 34f else 42f
    private val descriptionWidth = width - 2 * amountWidth - quantityWidth - 10f

    private lateinit var canvas: Canvas
    private var y = 0f
    private var page = 0

    private fun paint(size: Float, face: Typeface = sans, color: Int = PAPER_INK) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
        textSize = size * FINE
        typeface = face
        this.color = color
        // A joined "ff" can't be copied out of a PDF.
        fontFeatureSettings = "'liga' 0"
    }

    fun print() {
        newPage()
        when (style) {
            PaperStyle.CLASSIC -> classicHeader()
            PaperStyle.BAND -> bandHeader()
            PaperStyle.CENTRED -> centredHeader()
            PaperStyle.STRINGS -> stringsHeader()
        }
        if (paper.occasion.isNotEmpty()) {
            column(paper.occasion, body, left, width)
            y += if (paper.work.isEmpty()) 14f else 5f
        }
        if (paper.work.isNotEmpty()) {
            facts(left, width, paper.work)
            y += 14f
        }
        if (paper.rows.isNotEmpty()) table()
        totals()
        paper.sections.forEach { section ->
            // Keep a heading with the first lines under it.
            room(52f)
            y += 11f
            if (section.heading.isNotEmpty()) {
                column(section.heading, strong, left, width)
                y += 1f
            }
            flow(section.text, if (section.heading.isEmpty()) small else body)
        }
        if (paper.signatures.isNotEmpty()) signatures()
    }

    // Pages

    private fun newPage() {
        canvas = nextPage()
        page++
        y = MARGIN
        if (style == PaperStyle.STRINGS) canvas.drawRect(0f, 0f, SIDEBAR, PAPER_HEIGHT.toFloat(), fill(tint))
        if (page == 1) return
        if (style == PaperStyle.STRINGS) harpStrings(PAPER_HEIGHT * 0.25f)
        if (style == PaperStyle.BAND) canvas.drawRect(0f, 0f, PAPER_WIDTH.toFloat(), 14f, fill(accent))
        column(listOf(paper.title, paper.number).filled().joinToString(" ") + ", page $page", small, left, width)
        y += 12f
    }

    private fun room(height: Float) {
        if (y + height > BOTTOM) newPage()
    }

    // Four ways to start the first page

    /** Title and dates on the left, the business on the right. */
    private fun classicHeader() {
        val half = width / 2 - 10f
        val other = left + half + 20f
        column(paper.title, title, left, half)
        y += 10f
        facts(left, half)
        val leftEnd = y

        y = MARGIN + 4f
        logo(other, half, 62f, Layout.Alignment.ALIGN_NORMAL)
        business(other, half, name)
        y = maxOf(y, leftEnd) + 20f
        client(left, width)
        y += 12f
    }

    /** The business in white on a band of colour across the top. */
    private fun bandHeader() {
        val white = paint(24f, sansBold, Color.WHITE)
        val whiteSmall = paint(12f, color = mix(Color.WHITE, accent, 0.88f))
        val titlePaint = paint(22f, sansBold, Color.WHITE)
        val titleWidth = 150f
        val plate = if (logo == null) 0f else 66f
        // As wide as the logo needs, so a long one isn't shrunk to a line.
        val plateWidth = if (logo == null) 0f else ((plate - 12f) * logo.width / logo.height).coerceIn(plate - 12f, 150f) + 12f
        val textLeft = left + if (logo == null) 0f else plateWidth + 16f
        val textWidth = right - titleWidth - 12f - textLeft
        val nameLayout = lay(brand.name.ifEmpty { " " }, white, textWidth)
        val taglineLayout = if (brand.tagline.isEmpty()) null else lay(brand.tagline, whiteSmall, textWidth)
        val textHeight = nameLayout.height + (taglineLayout?.height ?: 0f)
        val content = maxOf(plate, textHeight)
        val band = content + 52f

        canvas.drawRect(0f, 0f, PAPER_WIDTH.toFloat(), band, fill(accent))
        if (logo != null) {
            // Logos often have a white background, so give every logo a white plate to sit on.
            val box = RectF(left, 26f + (content - plate) / 2, left + plateWidth, 26f + (content + plate) / 2)
            canvas.drawRoundRect(box, 8f, 8f, fill(Color.WHITE))
            box.inset(6f, 6f)
            canvas.drawBitmap(logo, null, fit(box), PICTURE)
        }
        y = 26f + (content - textHeight) / 2
        val baseline = y + nameLayout.baseline
        place(nameLayout, textLeft)
        taglineLayout?.let { place(it, textLeft) }
        val titleLayout = lay(paper.title, titlePaint, titleWidth, Layout.Alignment.ALIGN_OPPOSITE)
        y = baseline - titleLayout.baseline
        place(titleLayout, right - titleWidth)

        y = band + 22f
        val top = y
        client(left, 168f)
        var end = y
        y = top
        column("Details", label, left + 182f, 170f)
        facts(left + 182f, 178f)
        end = maxOf(end, y)
        if (brand.details.isNotEmpty()) {
            y = top
            column("From", label, left + 370f, 129f)
            brand.details.forEach { column(it, faint, left + 370f, 129f) }
        }
        y = maxOf(end, y) + 18f
    }

    /** Everything on the centre line, with a serif for the names, like a wedding invitation. */
    private fun centredHeader() {
        val centre = Layout.Alignment.ALIGN_CENTER
        y = MARGIN - 8f
        logo(left, width, 72f, centre)
        if (brand.name.isNotEmpty()) column(brand.name, paint(27f, serif, accent), left, width, centre)
        if (brand.tagline.isNotEmpty()) column(brand.tagline, paint(14f, serifItalic, PAPER_FAINT), left, width, centre)
        y += 5f
        if (brand.details.isNotEmpty()) column(brand.details.joinToString("  ·  ") { it.replace('\n', ' ') }, small, left + 40f, width - 80f, centre)
        y += 12f
        val fine = Paint().apply { color = accent; strokeWidth = 0.7f }
        val middle = left + width / 2
        canvas.drawLine(left, y, middle - 12f, y, fine)
        canvas.drawLine(middle + 12f, y, right, y, fine)
        // Three strings between the lines, the middle one longest.
        listOf(-4f to 5f, 0f to 8f, 4f to 5f).forEach { (dx, reach) -> canvas.drawLine(middle + dx, y - reach, middle + dx, y + reach, fine) }
        y += 16f
        column(paper.title, paint(20f, serif), left, width, centre)
        y += 14f
        val top = y
        client(left, width / 2 - 20f)
        val end = y
        y = top
        facts(left + width / 2 + 24f, width / 2 - 24f)
        y = maxOf(y, end) + 16f
    }

    /** The business and dates in a tinted column down the left, over a run of harp strings. */
    private fun stringsHeader() {
        val inner = SIDEBAR - 2 * SIDEBAR_PAD
        y = MARGIN
        logo(SIDEBAR_PAD, inner, 80f, Layout.Alignment.ALIGN_NORMAL)
        if (brand.name.isNotEmpty()) column(brand.name, paint(17f, sansBold, accent), SIDEBAR_PAD, inner)
        if (brand.tagline.isNotEmpty()) column(brand.tagline, small, SIDEBAR_PAD, inner)
        y += 8f
        brand.details.forEach { column(it, small, SIDEBAR_PAD, inner) }
        y += 16f
        paper.numbered().forEach { fact ->
            column(fact.label, label, SIDEBAR_PAD, inner)
            column(fact.value, body, SIDEBAR_PAD, inner)
            y += 5f
        }
        harpStrings(y + 24f)
        y = MARGIN - 4f
        column(paper.title, title, left, width)
        y += 14f
        client(left, width)
        y += 14f
    }

    /** Strings shorten towards the treble, and as on a harp every C and F stands out. */
    private fun harpStrings(from: Float) {
        val count = 12
        val gap = (SIDEBAR - 2 * SIDEBAR_PAD) / (count - 1)
        val tallest = minOf(PAPER_HEIGHT * 0.5f, PAPER_HEIGHT - from)
        if (tallest < 60f) return
        repeat(count) { i ->
            val marked = i % 7 == 1 || i % 7 == 4
            val string = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = mix(accent, Color.WHITE, if (marked) 0.75f else 0.28f)
                strokeWidth = 2f - 0.11f * i
            }
            val x = SIDEBAR_PAD + gap * i
            canvas.drawLine(x, PAPER_HEIGHT - tallest * (1f - 0.068f * i), x, PAPER_HEIGHT.toFloat(), string)
        }
    }

    // Parts of a page

    private fun facts(x: Float, space: Float, facts: List<PaperFact> = paper.numbered()) {
        val labels = 70f
        facts.forEach { fact ->
            val top = y
            column(fact.label, faint, x, labels)
            val end = y
            y = top
            column(fact.value, body, x + labels, space - labels)
            y = maxOf(y, end)
        }
    }

    private fun business(x: Float, space: Float, namePaint: TextPaint) {
        if (brand.name.isNotEmpty()) column(brand.name, namePaint, x, space)
        if (brand.tagline.isNotEmpty()) column(brand.tagline, faint, x, space)
        brand.details.forEach { column(it, faint, x, space) }
    }

    private fun client(x: Float, space: Float) {
        if (paper.client.isEmpty()) return
        column("For", label, x, space)
        paper.client.forEachIndexed { i, line -> column(line, if (i == 0) name else faint, x, space) }
    }

    private fun tableHead() {
        val banded = style == PaperStyle.BAND
        val ink = if (banded) label else small
        val height = lay("Item", ink, 100f).height
        val inset = if (banded) 8f else 0f
        if (banded) canvas.drawRect(left, y, right, y + height + 10f, fill(tint))
        val top = y + if (banded) 5f else 0f
        y = top
        column("Item", ink, left + inset, descriptionWidth)
        ending("Qty", ink, right - 2 * amountWidth, top)
        ending("Each", ink, right - amountWidth, top)
        ending("Amount", ink, right - inset, top)
        y += if (banded) 5f else 4f
        if (!banded) canvas.drawLine(left, y, right, y, rule)
        y += 7f
    }

    private fun table() {
        tableHead()
        val inset = if (style == PaperStyle.BAND) 8f else 0f
        paper.rows.forEach { row ->
            val height = lay(row.description, body, descriptionWidth - inset).height + 14f
            if (y + height > BOTTOM) {
                newPage()
                tableHead()
            }
            val top = y
            column(row.description, body, left + inset, descriptionWidth - inset)
            ending(row.quantity, body, right - 2 * amountWidth, top)
            ending(row.each, body, right - amountWidth, top)
            ending(row.amount, body, right - inset, top)
            y += 6f
            canvas.drawLine(left, y, right, y, rule)
            y += 8f
        }
    }

    private fun totals() {
        val last = paper.totals.indexOfLast { it.strong }
        paper.totals.forEachIndexed { i, fact ->
            // The amount that matters most is picked out in colour.
            val boxed = i == last && style == PaperStyle.BAND
            val ink = when {
                boxed -> paint(14f, sansBold, Color.WHITE)
                i == last -> paint(14f, sansBold, accent)
                fact.strong -> total
                else -> body
            }
            val height = lay(fact.label, ink, 200f).height + 4f
            room(height + if (boxed) 12f else 0f)
            if (boxed) {
                canvas.drawRoundRect(RectF(right - 252f, y, right, y + height + 8f), 5f, 5f, fill(accent))
                y += 6f
            }
            val top = y
            ending(fact.value, ink, right - if (style == PaperStyle.BAND) 8f else 0f, top)
            ending(fact.label, ink, right - amountWidth - 24f, top)
            y = top + height + if (boxed) 4f else 0f
        }
    }

    private fun signatures() {
        val space = (width - 28f) / 2
        val padHeight = space * Signature.HEIGHT / Signature.WIDTH
        room(padHeight + 92f)
        y += 22f
        val top = y
        var end = y
        paper.signatures.forEachIndexed { i, signed ->
            val x = left + i * (space + 28f)
            y = top
            column(signed.role, label, x, space)
            canvas.drawSignature(signed.signature, x, y, space, PAPER_INK)
            y += padHeight + 2f
            canvas.drawLine(x, y, x + space, y, Paint().apply { color = PAPER_FAINT; strokeWidth = 0.8f })
            y += 4f
            column(signed.name.ifBlank { "Name:" }, body, x, space)
            column(signed.note, small, x, space)
            end = maxOf(end, y)
        }
        y = end
    }

    // Drawing text and pictures

    /** Wrapped text, measured in points. */
    private class Words(val layout: StaticLayout) {
        val height = layout.height / FINE
        val baseline = layout.getLineBaseline(0) / FINE
    }

    private fun lay(text: String, paint: TextPaint, space: Float, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL) = Words(
        StaticLayout.Builder.obtain(text, 0, text.length, paint, (space * FINE).toInt()).setAlignment(align).setIncludePad(false).setLineSpacing(0f, 1.06f).build(),
    )

    private fun place(words: Words, x: Float) {
        fine(x, y) { words.layout.draw(canvas) }
        y += words.height
    }

    /** Runs [draw] with the canvas starting at [x] and [y], and scaled for text from [paint]. */
    private inline fun fine(x: Float, y: Float, draw: () -> Unit) {
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(1 / FINE, 1 / FINE)
        draw()
        canvas.restore()
    }

    /** Wrapped text at [x], moving down past it. */
    private fun column(text: String, paint: TextPaint, x: Float, space: Float, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL) =
        place(lay(text, paint, space, align), x)

    /** Text ending at [end], on the line starting at [top]. */
    private fun ending(text: String, paint: TextPaint, end: Float, top: Float) =
        fine(end - paint.measureText(text) / FINE, top - paint.fontMetrics.ascent / FINE) { canvas.drawText(text, 0f, 0f, paint) }

    /** Full-width text of any length, carried over to the next page line by line. */
    private fun flow(text: String, paint: TextPaint) {
        val layout = lay(text, paint, width).layout
        for (line in 0 until layout.lineCount) {
            val height = (layout.getLineBottom(line) - layout.getLineTop(line)) / FINE
            room(height)
            fine(left, y - paint.fontMetrics.ascent / FINE) { canvas.drawText(text, layout.getLineStart(line), layout.getLineVisibleEnd(line), 0f, 0f, paint) }
            y += height
        }
    }

    private fun logo(x: Float, space: Float, height: Float, align: Layout.Alignment) {
        if (logo == null) return
        val scale = minOf(space / logo.width, height / logo.height)
        val across = logo.width * scale
        val start = if (align == Layout.Alignment.ALIGN_CENTER) x + (space - across) / 2 else x
        canvas.drawBitmap(logo, null, RectF(start, y, start + across, y + logo.height * scale), PICTURE)
        y += logo.height * scale + 8f
    }

    private fun fit(box: RectF): RectF {
        val scale = minOf(box.width() / logo!!.width, box.height() / logo.height)
        val across = logo.width * scale / 2
        val down = logo.height * scale / 2
        return RectF(box.centerX() - across, box.centerY() - down, box.centerX() + across, box.centerY() + down)
    }

    private fun fill(colour: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colour }

    private companion object { val PICTURE = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG) }
}

/** [colour] at [strength] over [base]. Solid, because some printers handle see-through colours badly. */
fun mix(colour: Int, base: Int, strength: Float): Int {
    fun channel(shift: Int): Int = ((colour shr shift and 0xFF) * strength + (base shr shift and 0xFF) * (1 - strength)).toInt()
    return Color.rgb(channel(16), channel(8), channel(0))
}

/** Writes [paper] to [file] as a PDF. */
fun Context.writePdf(paper: Paper, logo: Bitmap?, file: File) {
    val pdf = PdfDocument()
    try {
        var open: PdfDocument.Page? = null
        var count = 0
        PaperPrinter(this, paper, logo) {
            open?.let(pdf::finishPage)
            pdf.startPage(PdfDocument.PageInfo.Builder(PAPER_WIDTH, PAPER_HEIGHT, ++count).create()).also { open = it }.canvas
        }.print()
        open?.let(pdf::finishPage)
        file.outputStream().use { pdf.writeTo(it) }
    } finally {
        pdf.close()
    }
}

/** The same pages, recorded so they can be shown on the screen at any size. */
fun Context.recordPages(paper: Paper, logo: Bitmap?): List<Picture> {
    val pages = mutableListOf<Picture>()
    PaperPrinter(this, paper, logo) {
        pages.lastOrNull()?.endRecording()
        Picture().also { pages += it }.beginRecording(PAPER_WIDTH, PAPER_HEIGHT)
    }.print()
    pages.last().endRecording()
    return pages
}

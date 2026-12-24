package app.harpy.feature.invoices

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import app.harpy.R
import java.io.File

/** A4 in points, 72 to the inch. */
const val PAPER_WIDTH = 595
const val PAPER_HEIGHT = 842

private const val MARGIN = 48f
private const val RIGHT = PAPER_WIDTH - MARGIN
private const val BOTTOM = PAPER_HEIGHT - 60f
private const val AMOUNT_WIDTH = 80f
private const val EACH_WIDTH = 80f
private const val QUANTITY_WIDTH = 40f
private const val DESCRIPTION_WIDTH = RIGHT - MARGIN - AMOUNT_WIDTH - EACH_WIDTH - QUANTITY_WIDTH - 12f

private const val INK = 0xFF17212B.toInt()
private const val FAINT = 0xFF4B5865.toInt()
private const val BLUE = 0xFF1E4E86.toInt()
private const val LINE = 0xFFCBD3DB.toInt()

/**
 * Lays a [Paper] out on A4 pages, starting a new page when one is full. [nextPage] ends the page
 * before and gives the canvas for the next, so the same drawing goes to a PDF or to a picture.
 */
class PaperPrinter(context: Context, private val nextPage: () -> Canvas) {
    private val regular: Typeface = context.resources.getFont(R.font.alegreya_sans_regular)
    private val bold: Typeface = context.resources.getFont(R.font.alegreya_sans_bold)
    private val body = paint(11.5f)
    private val faint = paint(11.5f, color = FAINT)
    private val small = paint(10f, color = FAINT)
    private val strong = paint(11.5f, bold)
    private val total = paint(14f, bold)
    private val heading = paint(15f, bold)
    private val title = paint(27f, bold, BLUE)
    private val rule = Paint().apply { color = LINE; strokeWidth = 0.8f }

    private lateinit var canvas: Canvas
    private var y = 0f
    private var page = 0

    private fun paint(size: Float, face: Typeface = regular, color: Int = INK) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        typeface = face
        this.color = color
        // Figures of equal width, so amounts line up.
        fontFeatureSettings = "lnum, tnum"
    }

    fun print(paper: Paper) {
        newPage(paper)
        header(paper)
        if (paper.occasion.isNotEmpty()) {
            column(paper.occasion, body, MARGIN, RIGHT - MARGIN)
            y += 14f
        }
        table(paper)
        totals(paper)
        paper.sections.forEach { section ->
            // Keep a heading with the first lines under it.
            room(paper, 48f)
            y += 12f
            if (section.heading.isNotEmpty()) column(section.heading, strong, MARGIN, RIGHT - MARGIN)
            flow(paper, section.text, if (section.heading.isEmpty()) small else body)
        }
    }

    private fun newPage(paper: Paper) {
        canvas = nextPage()
        page++
        y = MARGIN
        if (page > 1) {
            column("${paper.title} ${paper.number}, page $page", small, MARGIN, RIGHT - MARGIN)
            y += 12f
        }
    }

    private fun room(paper: Paper, height: Float) {
        if (y + height > BOTTOM) newPage(paper)
    }

    private fun lay(text: String, paint: TextPaint, width: Float): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width.toInt()).setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false)
            .setLineSpacing(0f, 1.12f).build()

    /** Wrapped text at [x], moving down past it. */
    private fun column(text: String, paint: TextPaint, x: Float, width: Float) {
        val layout = lay(text, paint, width)
        canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restore()
        y += layout.height
    }

    /** Text ending at [right], on the line starting at [top]. */
    private fun ending(text: String, paint: TextPaint, right: Float, top: Float) =
        canvas.drawText(text, right - paint.measureText(text), top - paint.fontMetrics.ascent, paint)

    /** Full-width text of any length, carried over to the next page line by line. */
    private fun flow(paper: Paper, text: String, paint: TextPaint) {
        val layout = lay(text, paint, RIGHT - MARGIN)
        for (line in 0 until layout.lineCount) {
            val height = (layout.getLineBottom(line) - layout.getLineTop(line)).toFloat()
            room(paper, height)
            canvas.drawText(text, layout.getLineStart(line), layout.getLineVisibleEnd(line), MARGIN, y - paint.fontMetrics.ascent, paint)
            y += height
        }
    }

    private fun header(paper: Paper) {
        val half = (RIGHT - MARGIN) / 2 - 10f
        val right = MARGIN + half + 20f

        column(paper.title, title, MARGIN, half)
        val leftTop = y + 10f
        y = MARGIN + 6f
        if (paper.business.isNotEmpty()) column(paper.business, heading, right, half)
        paper.businessDetails.forEach { column(it, faint, right, half) }
        val rightEnd = y

        y = leftTop
        val labels = 72f
        (listOf(PaperFact("Number", paper.number)) + paper.facts).forEach { fact ->
            val top = y
            column(fact.label, faint, MARGIN, labels)
            y = top
            column(fact.value, body, MARGIN + labels, half - labels)
        }
        y = maxOf(y, rightEnd) + 20f

        if (paper.client.isNotEmpty()) {
            column("For", small, MARGIN, half)
            paper.client.forEachIndexed { i, line -> column(line, if (i == 0) heading else faint, MARGIN, RIGHT - MARGIN) }
            y += 12f
        }
    }

    private fun tableHead() {
        val top = y
        column("Item", small, MARGIN, DESCRIPTION_WIDTH)
        ending("Qty", small, RIGHT - AMOUNT_WIDTH - EACH_WIDTH, top)
        ending("Each", small, RIGHT - AMOUNT_WIDTH, top)
        ending("Amount", small, RIGHT, top)
        y += 4f
        canvas.drawLine(MARGIN, y, RIGHT, y, rule)
        y += 7f
    }

    private fun table(paper: Paper) {
        tableHead()
        paper.rows.forEach { row ->
            val height = lay(row.description, body, DESCRIPTION_WIDTH).height + 14f
            if (y + height > BOTTOM) {
                newPage(paper)
                tableHead()
            }
            val top = y
            column(row.description, body, MARGIN, DESCRIPTION_WIDTH)
            ending(row.quantity, body, RIGHT - AMOUNT_WIDTH - EACH_WIDTH, top)
            ending(row.each, body, RIGHT - AMOUNT_WIDTH, top)
            ending(row.amount, body, RIGHT, top)
            y += 6f
            canvas.drawLine(MARGIN, y, RIGHT, y, rule)
            y += 8f
        }
    }

    private fun totals(paper: Paper) {
        paper.totals.forEach { fact ->
            val label = if (fact.strong) total else body
            val height = lay(fact.label, label, 200f).height + 4f
            room(paper, height)
            val top = y
            ending(fact.value, label, RIGHT, top)
            ending(fact.label, label, RIGHT - AMOUNT_WIDTH - 24f, top)
            y = top + height
        }
    }
}

/** Writes [paper] to [file] as a PDF. */
fun Context.writePdf(paper: Paper, file: File) {
    val pdf = PdfDocument()
    try {
        var open: PdfDocument.Page? = null
        var count = 0
        PaperPrinter(this) {
            open?.let(pdf::finishPage)
            pdf.startPage(PdfDocument.PageInfo.Builder(PAPER_WIDTH, PAPER_HEIGHT, ++count).create()).also { open = it }.canvas
        }.print(paper)
        open?.let(pdf::finishPage)
        file.outputStream().use { pdf.writeTo(it) }
    } finally {
        pdf.close()
    }
}

package app.harpy.feature.tax

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.res.ResourcesCompat
import app.harpy.R
import app.harpy.domain.asMoney
import app.harpy.domain.toDate
import java.io.ByteArrayOutputStream
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

// A4, in points.
private const val SHORT_SIDE = 595
private const val LONG_SIDE = 842
private const val MARGIN = 44f

private const val INK = 0xFF17212B.toInt()
private const val SOFT_INK = 0xFF4B5865.toInt()
private const val GREEN = 0xFF17493F.toInt()
private const val RULE = 0xFFCBD3DB.toInt()
private const val HEADING_FILL = 0xFFE6EEEA.toInt()

private const val LIST_TEXT = 8.5f

/**
 * Android starts every word on a whole pixel, and a page has only one of those to a point, so small
 * words would sit unevenly. Text is laid out this many times too big, then drawn that much smaller.
 */
private const val FINER = 16f

/** Space between the columns of a list. */
private const val GAP = 12f

/** No single word makes a column wider than this. */
private const val LONGEST_WORD = 90f

/** One long note mustn't squeeze the other columns. */
private const val LONGEST_LINE = 280f

/** Long notes are cut short here. The spreadsheet has all of them. */
private const val CELL_LINES = 8

/** Pictures taller than this many times their width go over several pages, or they would be too small to read. */
private const val TALLEST = 2.5f

/** What A4 is, near enough, so an invoice saved as one tall picture comes apart at its own pages. */
private const val PAGE_SHAPE = 1.414f

private val LIST_DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

/** Text that is ready to draw, measured in points. */
private class Words(private val layout: StaticLayout) {
    val height: Float get() = layout.height / FINER

    fun draw(canvas: Canvas, x: Float, y: Float) {
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(1 / FINER, 1 / FINER)
        layout.draw(canvas)
        canvas.restore()
    }
}

private fun TextPaint.lengthOf(text: String): Float = measureText(text) / FINER

/** Draws the totals, then every list, then the receipts. Null when the receipts can't be put into it. */
fun taxPdf(context: Context, pack: TaxPack): TaxPdf? {
    val regular = ResourcesCompat.getFont(context, R.font.alegreya_sans_regular) ?: Typeface.DEFAULT
    val bold = ResourcesCompat.getFont(context, R.font.alegreya_sans_bold) ?: Typeface.DEFAULT_BOLD
    val serif = ResourcesCompat.getFont(context, R.font.alegreya_bold) ?: Typeface.DEFAULT_BOLD
    val pdf = PdfDocument()
    val pages = try {
        TaxPages(pdf, pack.summary, regular, bold, serif).draw(pack)
        ByteArrayOutputStream().also { pdf.writeTo(it) }.toByteArray()
    } finally {
        pdf.close()
    }
    return TaxPdf.withPhotos(pages, pack.receipts.map { it.photo })
}

private class TaxPages(private val pdf: PdfDocument, private val summary: SummaryDocument, private val regular: Typeface, private val bold: Typeface, private val serif: Typeface) {
    private var landscape = false
    private var number = 0
    private lateinit var page: PdfDocument.Page
    private var y = MARGIN
    private val width get() = (if (landscape) LONG_SIDE else SHORT_SIDE) - 2 * MARGIN
    private val bottom get() = (if (landscape) SHORT_SIDE else LONG_SIDE) - MARGIN
    private val rule = Paint().apply { color = RULE; strokeWidth = 0.75f }

    fun draw(pack: TaxPack) {
        startPage()
        totals()
        val lists = pack.lists.filter { it.rows.size > (it.headingRow ?: -1) + 1 }
        if (lists.isNotEmpty()) newPage(landscape = true)
        lists.forEachIndexed { i, sheet -> list(sheet, first = i == 0) }
        pack.receipts.forEachIndexed(::receipt)
        pdf.finishPage(page)
    }

    private fun totals() {
        paragraph(summary.title, paint(24f, GREEN, serif))
        paragraph(summary.business.joinToString("\n"), paint(11.5f, INK))
        summary.sections.forEach { section ->
            // Keeps a heading with the first line under it.
            room(66f)
            y += 9f
            paragraph(section.title, paint(14f, GREEN, serif))
            y += 1f
            section.lines.forEach(::amount)
            if (section.note.isNotBlank()) paragraph(section.note, paint(9.5f, SOFT_INK))
        }
        y += 10f
        room(40f)
        summary.notes.forEach { paragraph(it, paint(10f, SOFT_INK)); y += 2f }
    }

    private fun amount(line: SummaryLine) {
        val paint = paint(11.5f, INK, if (line.total) bold else regular)
        val label = layout(line.label, paint, width - 100f)
        room(label.height + 8f)
        if (line.total) {
            page.canvas.drawLine(MARGIN, y + 1f, MARGIN + width, y + 1f, rule)
            y += 3f
        }
        layout(line.cents.asMoney(), paint, width, toTheRight = true).draw(page.canvas, MARGIN, y)
        place(label)
        y += 1.5f
    }

    // Lists

    /** One of the spreadsheet's sheets. Columns with nothing in them are left out, to give the others room. */
    private fun list(sheet: Sheet, first: Boolean) {
        val heading = sheet.rows[sheet.headingRow ?: 0]
        val rows = sheet.rows.drop((sheet.headingRow ?: 0) + 1)
        // A row with one thing in it is a heading or a note, and runs across the whole list.
        val table = rows.filter { !it.isAlone }
        val shown = heading.indices.filter { column -> table.any { it.getOrNull(column).text.isNotBlank() } }
        val small = paint(LIST_TEXT, INK)
        val strong = paint(LIST_TEXT, INK, bold)
        val columns = columnsFor(shown, heading, table, strong)

        if (!first) y += 20f
        room(90f)
        paragraph(sheet.name, paint(14f, GREEN, serif))
        y += 3f

        fun headings() {
            val cells = columns.map { layout(heading[it.index].text, strong, it.width, it.isAmount) }
            val height = cells.maxOf { it.height } + 6f
            page.canvas.drawRect(MARGIN, y, MARGIN + width, y + height, Paint().apply { color = HEADING_FILL })
            y += 3f
            place(columns, cells)
            y += height - 3f
        }

        headings()
        rows.forEachIndexed { i, row ->
            if (row.all { it.text.isBlank() }) { y += 4f; return@forEachIndexed }
            val style = if (row.any { it.isBold }) strong else small
            if (row.isAlone) {
                val line = layout(row.first { it.text.isNotBlank() }.text, style, width - 2 * GAP)
                if (room(line.height + 6f)) headings()
                y += 3f
                place(line, MARGIN + GAP / 2)
                y += 3f
                return@forEachIndexed
            }
            val cells = columns.map { layout(row.getOrNull(it.index).text, style, it.width, it.isAmount, CELL_LINES) }
            val height = cells.maxOf { it.height } + 4f
            // Keeps the total with the row above it.
            if (room(if (i == rows.lastIndex - 1) height + 20f else height)) headings()
            y += 2f
            place(columns, cells)
            y += height - 2f
            page.canvas.drawLine(MARGIN, y, MARGIN + width, y, rule)
        }
    }

    private class Column(val index: Int, val isAmount: Boolean, val x: Float, val width: Float)

    /** Every column gets its longest word, and what is left goes to the ones whose text would otherwise wrap. */
    private fun columnsFor(shown: List<Int>, heading: List<Cell>, rows: List<List<Cell>>, paint: TextPaint): List<Column> {
        class Need(val index: Int, val isAmount: Boolean, val least: Float, val most: Float)
        val needs = shown.map { index ->
            val cells = rows.mapNotNull { it.getOrNull(index) }.filter { it.text.isNotBlank() }
            val isAmount = cells.none { it is Cell.Text || it is Cell.Date }
            val words = heading[index].text.split(' ') + cells.flatMap { if (it is Cell.Text) it.text.split(' ', '\n') else listOf(it.text) }
            val least = words.maxOf { paint.lengthOf(it) }.coerceAtMost(LONGEST_WORD) + 1
            Need(index, isAmount, least, maxOf(least, cells.maxOf { paint.lengthOf(it.text) }.coerceAtMost(LONGEST_LINE) + 1))
        }
        val space = width - GAP * needs.size
        val least = needs.sumOf { it.least.toDouble() }.toFloat()
        val more = needs.sumOf { (it.most - it.least).toDouble() }.toFloat()
        val share = if (more > 0) (space - least) / more else 0f
        var x = MARGIN + GAP / 2
        return needs.map { need ->
            val width = when {
                least > space -> need.least * space / least
                share < 1 -> need.least + (need.most - need.least) * share
                else -> need.most + (space - least - more) / needs.size
            }
            Column(need.index, need.isAmount, x, width).also { x += width + GAP }
        }
    }

    private fun place(columns: List<Column>, cells: List<Words>) = columns.zip(cells).forEach { (column, cell) -> cell.draw(page.canvas, column.x, y) }

    // Receipts

    private fun receipt(index: Int, receipt: ReceiptPage) {
        // One stand-in for all of a receipt's pages, so that its photo is only in the file once.
        val standIn = Bitmap.createBitmap(IntArray(standInWidth(index)) { Color.WHITE }, standInWidth(index), 1, Bitmap.Config.RGB_565)
        val shape = receipt.photo.height.toFloat() / receipt.photo.width
        val parts = if (shape <= TALLEST) 1 else (shape / PAGE_SHAPE).roundToInt()
        repeat(parts) { part ->
            newPage(landscape = false)
            paragraph(receipt.name + if (parts > 1) ", part ${part + 1} of $parts" else "", paint(14f, GREEN, serif))
            paragraph(receipt.detail, paint(11.5f, INK))
            y += 6f
            val space = bottom - y
            val scale = minOf(width / receipt.photo.width, space * parts / receipt.photo.height)
            val height = receipt.photo.height * scale
            val top = y - part * height / parts
            page.canvas.save()
            page.canvas.clipRect(MARGIN, y, MARGIN + width, y + height / parts)
            page.canvas.drawBitmap(standIn, null, RectF(MARGIN, top, MARGIN + receipt.photo.width * scale, top + height), null)
            page.canvas.restore()
        }
    }

    // Pages

    private fun paragraph(text: String, paint: TextPaint) = layout(text, paint, width).let { room(it.height); place(it) }

    private fun place(words: Words, x: Float = MARGIN) {
        words.draw(page.canvas, x, y)
        y += words.height
    }

    /** Starts a new page when [height] won't fit on this one, and says whether it did. */
    private fun room(height: Float): Boolean {
        if (y + height <= bottom) return false
        newPage(landscape)
        return true
    }

    private fun newPage(landscape: Boolean) {
        pdf.finishPage(page)
        this.landscape = landscape
        startPage()
    }

    private fun startPage() {
        number++
        page = pdf.startPage(PdfDocument.PageInfo.Builder(if (landscape) LONG_SIDE else SHORT_SIDE, if (landscape) SHORT_SIDE else LONG_SIDE, number).create())
        y = MARGIN
        val footer = "${summary.title}, page $number"
        layout(footer, paint(8.5f, SOFT_INK), width, toTheRight = true).draw(page.canvas, MARGIN, bottom + 12f)
    }

    private fun layout(text: String, paint: TextPaint, width: Float, toTheRight: Boolean = false, lines: Int = Int.MAX_VALUE) = Words(
        StaticLayout.Builder.obtain(text, 0, text.length, paint, ceil(width * FINER).toInt())
            .setAlignment(if (toTheRight) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END.takeIf { lines != Int.MAX_VALUE }).build(),
    )

    private fun paint(size: Float, color: Int, typeface: Typeface = regular) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
        textSize = size * FINER
        this.color = color
        this.typeface = typeface
        // A joined "ff" can't be copied out of a PDF.
        fontFeatureSettings = "'liga' 0"
    }
}

/** The cell as it is printed, which is how the spreadsheet shows it. */
internal val Cell?.text: String
    get() = when (this) {
        null, Cell.Empty -> ""
        is Cell.Text -> text
        is Cell.Money -> cents.asMoney()
        is Cell.Date -> epochDay.toDate().format(LIST_DATE)
        is Cell.Number -> "%,.1f".format(Locale.ENGLISH, value)
        is Cell.Percent -> "$percent%"
        is Cell.ColumnTotal -> result.text
    }

private val Cell.isBold: Boolean
    get() = when (this) {
        is Cell.Text -> bold
        is Cell.Money -> bold
        is Cell.Number -> bold
        is Cell.ColumnTotal -> result.isBold
        else -> false
    }

private val List<Cell>.isAlone: Boolean get() = count { it.text.isNotBlank() } == 1

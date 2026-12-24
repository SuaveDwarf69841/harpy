package app.harpy.feature.tax

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.res.ResourcesCompat
import app.harpy.R
import app.harpy.domain.asMoney
import java.io.ByteArrayOutputStream

// A4, in points.
private const val PAGE_WIDTH = 595
private const val PAGE_HEIGHT = 842
private const val MARGIN = 44f

private const val INK = 0xFF17212B.toInt()
private const val SOFT_INK = 0xFF4B5865.toInt()
private const val GREEN = 0xFF17493F.toInt()
private const val RULE = 0xFFCBD3DB.toInt()

/** Draws the yearly summary as an A4 PDF, going on to more pages if it needs them. */
fun summaryPdf(context: Context, document: SummaryDocument): ByteArray {
    val regular = ResourcesCompat.getFont(context, R.font.alegreya_sans_regular) ?: Typeface.DEFAULT
    val bold = ResourcesCompat.getFont(context, R.font.alegreya_sans_bold) ?: Typeface.DEFAULT_BOLD
    val serif = ResourcesCompat.getFont(context, R.font.alegreya_bold) ?: Typeface.DEFAULT_BOLD
    val pdf = PdfDocument()
    try {
        SummaryPages(pdf, regular, bold, serif).draw(document)
        return ByteArrayOutputStream().also { pdf.writeTo(it) }.toByteArray()
    } finally {
        pdf.close()
    }
}

private class SummaryPages(private val pdf: PdfDocument, private val regular: Typeface, private val bold: Typeface, private val serif: Typeface) {
    private var page = pdf.startPage(info(1))
    private var y = MARGIN
    private val width = PAGE_WIDTH - 2 * MARGIN
    private val bottom = PAGE_HEIGHT - MARGIN
    private val rule = Paint().apply { color = RULE; strokeWidth = 0.75f }

    fun draw(document: SummaryDocument) {
        paragraph(document.title, paint(24f, GREEN, serif))
        paragraph(document.business.joinToString("\n"), paint(11.5f, INK))
        document.sections.forEach { section ->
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
        document.notes.forEach { paragraph(it, paint(10f, SOFT_INK)); y += 2f }
        pdf.finishPage(page)
    }

    private fun amount(line: SummaryLine) {
        val paint = paint(11.5f, INK, if (line.total) bold else regular)
        val money = line.cents.asMoney()
        val label = layout(line.label, paint, width - 100f)
        room(label.height + 8f)
        if (line.total) {
            page.canvas.drawLine(MARGIN, y + 1f, MARGIN + width, y + 1f, rule)
            y += 3f
        }
        page.canvas.drawText(money, MARGIN + width - paint.measureText(money), y + label.getLineBaseline(0), paint)
        place(label)
        y += 1.5f
    }

    private fun paragraph(text: String, paint: TextPaint) = layout(text, paint, width).let { room(it.height.toFloat()); place(it) }

    private fun place(layout: StaticLayout) {
        page.canvas.save()
        page.canvas.translate(MARGIN, y)
        layout.draw(page.canvas)
        page.canvas.restore()
        y += layout.height
    }

    /** Starts a new page when [height] won't fit on this one. */
    private fun room(height: Float) {
        if (y + height <= bottom) return
        pdf.finishPage(page)
        page = pdf.startPage(info(page.info.pageNumber + 1))
        y = MARGIN
    }

    private fun info(number: Int) = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, number).create()

    private fun layout(text: String, paint: TextPaint, width: Float) =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width.toInt()).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()

    private fun paint(size: Float, color: Int, typeface: Typeface = regular) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
        textSize = size
        this.color = color
        this.typeface = typeface
        // A joined "ff" can't be copied out of a PDF.
        fontFeatureSettings = "'liga' 0"
    }
}

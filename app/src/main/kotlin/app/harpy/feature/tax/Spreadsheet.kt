package app.harpy.feature.tax

import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/*
 * A small writer for .xlsx files: several sheets, real dates and dollar amounts, bold headings and
 * totals. An .xlsx is a zip of XML parts, so this avoids adding a large library to the app.
 * Text is always written as text, so a client's name can never be run as a formula.
 */

sealed interface Cell {
    data class Text(val text: String, val bold: Boolean = false) : Cell
    data class Money(val cents: Long, val bold: Boolean = false) : Cell
    data class Date(val epochDay: Long) : Cell
    data class Number(val value: Double, val bold: Boolean = false) : Cell
    data class Percent(val percent: Int) : Cell

    /** Adds up the column above, from the row after the heading. [result] is what it comes to. */
    data class ColumnTotal(val result: Cell) : Cell
    data object Empty : Cell
}

/** [widths] are in characters. [headingRow] is the index of the row to repeat and freeze, if there is one. */
class Sheet(val name: String, val widths: List<Int>, val rows: List<List<Cell>>, val headingRow: Int? = null)

fun workbook(sheets: List<Sheet>): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        fun part(path: String, body: String) {
            zip.putNextEntry(ZipEntry(path))
            zip.write("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>$body""".toByteArray())
            zip.closeEntry()
        }
        part(
            "[Content_Types].xml",
            """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""" +
                """<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/>""" +
                """<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>""" +
                """<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""" +
                sheets.indices.joinToString("") { """<Override PartName="/xl/worksheets/sheet${it + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""" } +
                "</Types>",
        )
        part("_rels/.rels", """<Relationships xmlns="$PACKAGE_RELS"><Relationship Id="rId1" Type="$OFFICE_RELS/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
        part(
            "xl/workbook.xml",
            """<workbook xmlns="$MAIN" xmlns:r="$OFFICE_RELS"><sheets>""" +
                sheets.mapIndexed { i, sheet -> """<sheet name="${xml(sheet.name)}" sheetId="${i + 1}" r:id="rId${i + 1}"/>""" }.joinToString("") +
                "</sheets></workbook>",
        )
        part(
            "xl/_rels/workbook.xml.rels",
            """<Relationships xmlns="$PACKAGE_RELS">""" +
                sheets.indices.joinToString("") { """<Relationship Id="rId${it + 1}" Type="$OFFICE_RELS/worksheet" Target="worksheets/sheet${it + 1}.xml"/>""" } +
                """<Relationship Id="rId${sheets.size + 1}" Type="$OFFICE_RELS/styles" Target="styles.xml"/></Relationships>""",
        )
        part("xl/styles.xml", STYLES)
        sheets.forEachIndexed { i, sheet -> part("xl/worksheets/sheet${i + 1}.xml", sheet.toXml()) }
    }
    return out.toByteArray()
}

private const val MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
private const val OFFICE_RELS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
private const val PACKAGE_RELS = "http://schemas.openxmlformats.org/package/2006/relationships"

/** Positions in cellXfs below. */
private object Style {
    const val PLAIN = 0
    const val BOLD = 1
    const val MONEY = 2
    const val MONEY_BOLD = 3
    const val DATE = 4
    const val NUMBER = 5
    const val NUMBER_BOLD = 6
    const val PERCENT = 7
    const val HEADING = 8
}

private const val STYLES = """<styleSheet xmlns="$MAIN">""" +
    """<numFmts count="4"><numFmt numFmtId="164" formatCode="&quot;${'$'}&quot;#,##0.00;\-&quot;${'$'}&quot;#,##0.00"/><numFmt numFmtId="165" formatCode="d\ mmm\ yyyy"/>""" +
    """<numFmt numFmtId="166" formatCode="#,##0.0"/><numFmt numFmtId="167" formatCode="0&quot;%&quot;"/></numFmts>""" +
    """<fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font></fonts>""" +
    """<fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill>""" +
    """<fill><patternFill patternType="solid"><fgColor rgb="FFD6E5F7"/><bgColor indexed="64"/></patternFill></fill></fills>""" +
    """<borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>""" +
    """<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>""" +
    """<cellXfs count="9"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>""" +
    """<xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/>""" +
    """<xf numFmtId="164" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>""" +
    """<xf numFmtId="164" fontId="1" fillId="0" borderId="0" xfId="0" applyNumberFormat="1" applyFont="1"/>""" +
    """<xf numFmtId="165" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1" applyAlignment="1"><alignment horizontal="left"/></xf>""" +
    """<xf numFmtId="166" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>""" +
    """<xf numFmtId="166" fontId="1" fillId="0" borderId="0" xfId="0" applyNumberFormat="1" applyFont="1"/>""" +
    """<xf numFmtId="167" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>""" +
    """<xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1"/></cellXfs>""" +
    """<cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>"""

private fun Sheet.toXml(): String = buildString {
    // Prints on A4, landscape, as wide as the page.
    append("""<worksheet xmlns="$MAIN"><sheetPr><pageSetUpPr fitToPage="1"/></sheetPr>""")
    if (headingRow != null) {
        append("""<sheetViews><sheetView workbookViewId="0"><pane ySplit="${headingRow + 1}" topLeftCell="A${headingRow + 2}" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews>""")
    }
    append("<cols>")
    widths.forEachIndexed { i, width -> append("""<col min="${i + 1}" max="${i + 1}" width="$width" customWidth="1"/>""") }
    append("</cols><sheetData>")
    rows.forEachIndexed { r, cells ->
        append("""<row r="${r + 1}">""")
        cells.forEachIndexed { c, cell -> append(cell.toXml("${column(c)}${r + 1}", column(c), r, this@toXml)) }
        append("</row>")
    }
    append("""</sheetData><pageSetup paperSize="9" orientation="landscape" fitToWidth="1" fitToHeight="0"/></worksheet>""")
}

private fun Cell.toXml(ref: String, column: String, row: Int, sheet: Sheet, formula: String = ""): String = when (this) {
    Cell.Empty -> ""
    is Cell.Text -> {
        val style = when { row == sheet.headingRow -> Style.HEADING; bold -> Style.BOLD; else -> Style.PLAIN }
        """<c r="$ref" s="$style" t="inlineStr"><is><t xml:space="preserve">${xml(text)}</t></is></c>"""
    }
    is Cell.Money -> number(ref, if (bold) Style.MONEY_BOLD else Style.MONEY, "%s%d.%02d".format(Locale.ROOT, if (cents < 0) "-" else "", kotlin.math.abs(cents) / 100, kotlin.math.abs(cents) % 100), formula)
    // Spreadsheets count days from 30 December 1899.
    is Cell.Date -> number(ref, Style.DATE, "${epochDay + 25_569}", formula)
    is Cell.Number -> number(ref, if (bold) Style.NUMBER_BOLD else Style.NUMBER, "$value", formula)
    is Cell.Percent -> number(ref, Style.PERCENT, "$percent", formula)
    is Cell.ColumnTotal -> result.toXml(ref, column, row, sheet, "<f>SUM($column${(sheet.headingRow ?: 0) + 2}:$column$row)</f>")
}

private fun number(ref: String, style: Int, value: String, formula: String) = """<c r="$ref" s="$style">$formula<v>$value</v></c>"""

/** 0 is A, 25 is Z, 26 is AA. */
internal fun column(index: Int): String = (if (index >= 26) column(index / 26 - 1) else "") + ('A' + index % 26)

/** Escapes text and drops characters that XML can't hold, which would make the whole file unreadable. */
internal fun xml(text: String): String = buildString {
    var i = 0
    while (i < text.length) {
        val code = text.codePointAt(i)
        i += Character.charCount(code)
        when {
            code == '&'.code -> append("&amp;")
            code == '<'.code -> append("&lt;")
            code == '>'.code -> append("&gt;")
            code == '"'.code -> append("&quot;")
            code == 0x9 || code == 0xA || code == 0xD || code in 0x20..0xD7FF || code in 0xE000..0xFFFD || code >= 0x10000 -> appendCodePoint(code)
        }
    }
}

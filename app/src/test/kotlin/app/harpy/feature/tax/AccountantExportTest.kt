package app.harpy.feature.tax

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.harpy.ShadowPdf
import app.harpy.data.*
import app.harpy.domain.FinancialYear
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

@RunWith(RobolectricTestRunner::class)
class AccountantExportTest {
    @get:Rule val folder = TemporaryFolder()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val today = LocalDate.of(2026, 12, 24).toEpochDay()
    private val year = FinancialYear(2027)

    private fun export(data: HarpyData, target: File = File(folder.root, "export.zip")): File {
        val receipts = folder.root.resolve("receipts").apply { mkdirs() }
        data.expenses.mapNotNull { it.receiptFile }.filter { it != "missing.jpg" }.forEach { File(receipts, File(it).name).writeText("photo $it") }
        writeAccountantExport(target, data.taxYear(year), data.basQuarters(year, today), data.settings, today, { File(receipts, it) }) { summaryPdf(context, it) }
        return target
    }

    /** Also leaves the files in app/build/exports, to open and look at. */
    @Test fun holdsTheSummaryTheSpreadsheetAndTheReceipts() {
        File("build/exports").mkdirs()
        val data = TaxSample.create(today)
        ZipFile(export(data, File("build/exports/sample.zip"))).use { zip ->
            assertEquals(1, ShadowPdf.savePages("tax-pdf"))
            val names = zip.entries().asSequence().map { it.name }.toList()
            assertEquals("Tax summary 2026-27.pdf", names[0])
            assertEquals("Tax records 2026-27.xlsx", names[1])
            assertEquals(listOf("Receipts/R001 2026-10-05 Harp Strings Direct.jpg", "Receipts/R002 2026-11-29 Musicians Insurance.jpg"), names.drop(2))
            assertEquals("photo strings.jpg", zip.getInputStream(zip.getEntry(names[2])).reader().readText())
            assertEquals("%PDF", zip.getInputStream(zip.getEntry(names[0])).readNBytes(4).decodeToString())
        }
    }

    @Test fun registeredSample() {
        File("build/exports").mkdirs()
        export(TaxSample.create(today, registered = true), File("build/exports/registered.zip"))
        assertEquals("a year with GST still fits on one page", 1, ShadowPdf.savePages("tax-pdf-registered"))
    }

    @Test fun aLongListRunsOnToMorePages() {
        File("build/exports").mkdirs()
        val equipment = List(60) { Equipment(it + 1L, name = "Item $it with a name so long that it has to wrap on to a second line of the summary page, because it lists every last part of the set", boughtDate = today, amountCents = 10_000) }
        export(HarpyData(equipment = equipment), File("build/exports/long.zip"))
        assertEquals(3, ShadowPdf.savePages("tax-pdf-long"))
    }

    @Test fun summaryAndSpreadsheetAgree() {
        val tax = TaxSample.create(today).taxYear(year)
        val document = tax.document(Settings(), today)
        val totals = document.sections.associate { it.title to it.lines.last().cents }
        document.sections.filter { it.lines.size > 1 }.forEach { section ->
            assertEquals(section.title, section.lines.last().cents, section.lines.dropLast(1).sumOf { it.cents })
        }
        assertEquals(totals.getValue("Result"), totals.getValue("Income") - totals.getValue("Running costs") - totals.getValue("Car travel") - totals.getValue("Harps and equipment"))
    }

    @Test fun equipmentAndStatementsHaveTheirOwnSheets() {
        val sheets = ZipFile(export(TaxSample.create(today, registered = true))).use { zip ->
            ZipInputStream(zip.getInputStream(zip.getEntry("Tax records 2026-27.xlsx"))).use { book ->
                generateSequence { book.nextEntry }.map { it.name to book.readBytes().decodeToString() }.toMap()
            }
        }
        val names = Regex("<sheet name=\"([^\"]+)\"").findAll(sheets.getValue("xl/workbook.xml")).map { it.groupValues[1] }.toList()
        assertEquals(listOf("Summary", "Tax return", "Income", "Running costs", "Equipment", "BAS", "Trips"), names)
        val equipment = sheets.getValue("xl/worksheets/sheet5.xml")
        assertTrue(equipment, equipment.contains("Not claimed, because it was first used before July 2023"))
        assertTrue(equipment, equipment.contains("Photo missing"))
        assertTrue(sheets.getValue("xl/worksheets/sheet6.xml").contains("October to December 2026"))
    }

    @Test fun aSavedNameCannotReachOutsideTheReceiptFolder() {
        File(folder.root, "secret.jpg").writeText("secret")
        val asked = mutableListOf<String>()
        val data = HarpyData(expenses = listOf(Expense(1, today, "../..", receiptFile = "../secret.jpg")))
        writeAccountantExport(File(folder.root, "x.zip"), data.taxYear(year), emptyList(), Settings(), today, { asked += it; File(folder.root, "none/$it") }) { ByteArray(0) }
        assertEquals(listOf("secret.jpg"), asked)
    }

    @Test fun aFailedExportLeavesNothingBehind() {
        val target = File(folder.root, "broken.zip")
        assertThrows(IOException::class.java) {
            writeAccountantExport(target, HarpyData().taxYear(year), emptyList(), Settings(), today, { File(it) }) { throw IOException("disk full") }
        }
        assertFalse(target.exists())
    }

    @Test fun spreadsheetKeepsAwkwardTextAsText() {
        val bytes = workbook(listOf(Sheet("A & B", listOf(10), listOf(listOf(Cell.Text("=1+1 <b> \u0000\uD83C\uDFB5 \"x\"")), listOf(Cell.Money(-5)), listOf(Cell.ColumnTotal(Cell.Money(-5)))), headingRow = 0)))
        val sheet = ZipInputStream(bytes.inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.first { it.name == "xl/worksheets/sheet1.xml" }
            zip.readBytes().decodeToString()
        }
        assertTrue(sheet, sheet.contains("""t="inlineStr"><is><t xml:space="preserve">=1+1 &lt;b&gt; 🎵 &quot;x&quot;</t>"""))
        assertTrue(sheet, sheet.contains("<v>-0.05</v>"))
        assertTrue(sheet, sheet.contains("<f>SUM(A2:A2)</f>"))
        assertEquals(listOf("A", "Z", "AA", "AZ", "BA"), listOf(0, 25, 26, 51, 52).map(::column))
    }
}

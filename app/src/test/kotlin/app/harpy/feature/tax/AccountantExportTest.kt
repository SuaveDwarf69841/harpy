package app.harpy.feature.tax

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import app.harpy.ShadowPdf
import app.harpy.data.*
import app.harpy.domain.FinancialYear
import org.junit.After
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

    private val receipts by lazy { folder.root.resolve("receipts").apply { mkdirs() } }

    /** A photo with the date across it, or bytes that no PDF could hold. */
    private fun photo(name: String, width: Int = 600, height: Int = 800, isPicture: Boolean = true): File = File(receipts, name).also { file ->
        if (!isPicture) return@also file.writeText("photo $name")
        val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(picture).apply { drawColor(Color.rgb(240, 236, 220)); drawText(name, 40f, 90f, Paint().apply { textSize = 48f }) }
        file.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 80, it) }
    }

    private fun export(data: HarpyData, target: File = File(folder.root, "export.zip")): File {
        writeAccountantExport(target, data.taxYear(year), data.basQuarters(year, today), data.settings, today, { File(receipts, it) }) { taxPdf(context, it) }
        return target
    }

    private fun ZipFile.names() = entries().asSequence().map { it.name }.toList()
    private fun ZipFile.read(name: String) = getInputStream(getEntry(name)).readBytes()

    @After fun usualPdf() { ShadowPdf.written = "%PDF".toByteArray() }

    /** Also leaves the files in app/build/exports, to open and look at. */
    @Test fun holdsAPdfWithTheReceiptsAndTheSpreadsheet() {
        File("build/exports").mkdirs()
        ShadowPdf.written = javaClass.getResource("/stand-ins-2025.pdf")!!.readBytes()
        val strings = photo("strings.jpg")
        val insurance = photo("insurance.jpg", 500, 2_120)
        ZipFile(export(TaxSample.create(today), File("build/exports/sample.zip"))).use { zip ->
            assertEquals(listOf("Tax records 2026-27.pdf", "Tax records 2026-27.xlsx"), zip.names())
            val pdf = zip.read("Tax records 2026-27.pdf")
            File("build/exports/sample.pdf").writeBytes(pdf)
            val text = String(pdf, Charsets.ISO_8859_1)
            assertTrue("each photo goes in once, just as it was saved", listOf(strings, insurance).all { text.split(String(it.readBytes(), Charsets.ISO_8859_1)).size == 2 })
            // A page of totals, two of lists, one receipt, and one three pages long.
            assertEquals(List(1) { "595x842" } + List(2) { "842x595" } + List(4) { "595x842" }, ShadowPdf.sizes)
            ShadowPdf.savePages("tax-pdf")
        }
    }

    @Test fun photosThatCannotGoInThePdfGetAFolder() {
        photo("strings.jpg", isPicture = false)
        photo("insurance.jpg", isPicture = false)
        ZipFile(export(TaxSample.create(today))).use { zip ->
            assertEquals(listOf("Receipts/R001 2026-10-05 Harp Strings Direct.jpg", "Receipts/R002 2026-11-29 Musicians Insurance.jpg"), zip.names().drop(2))
            assertEquals("photo strings.jpg", zip.read(zip.names()[2]).decodeToString())
        }
    }

    /** A newer Android could lay its PDFs out differently. The receipts have to arrive all the same. */
    @Test fun aPdfThatCannotBeAddedToSendsTheReceiptsBesideIt() {
        photo("strings.jpg")
        photo("insurance.jpg")
        ZipFile(export(TaxSample.create(today))).use { zip ->
            assertEquals(listOf("Receipts/R001 2026-10-05 Harp Strings Direct.jpg", "Receipts/R002 2026-11-29 Musicians Insurance.jpg"), zip.names().drop(2))
            assertEquals("%PDF", zip.read("Tax records 2026-27.pdf").decodeToString())
            assertTrue("no blank pages are left where they would have been", ShadowPdf.sizes.drop(1).all { it == "842x595" })
        }
    }

    @Test fun registeredSample() {
        export(TaxSample.create(today, registered = true))
        ShadowPdf.savePages("tax-pdf-registered")
        assertEquals("a year with GST still has its totals on one page", listOf("595x842", "842x595"), ShadowPdf.sizes.take(2))
    }

    @Test fun aQuarterHasOnlyItsOwnRecords() {
        val data = TaxSample.create(today, registered = true)
        val quarter = data.basQuarters(year, today).single { it.quarter.number == 2 }
        val target = File(folder.root, "quarter.zip")
        ShadowPdf.written = javaClass.getResource("/stand-ins-2025.pdf")!!.readBytes()
        photo("strings.jpg")
        photo("insurance.jpg")
        writeQuarterExport(target, data.taxYear(year), quarter, data.settings, today, { File(receipts, it) }) { taxPdf(context, it) }
        ShadowPdf.savePages("tax-pdf-quarter")
        ZipFile(target).use { zip ->
            assertEquals(listOf("BAS October to December 2026.pdf", "BAS October to December 2026.xlsx"), zip.names())
            val sheets = sheets(zip.read("BAS October to December 2026.xlsx"))
            assertEquals(listOf("Summary", "Money received", "Money paid"), sheetNames(sheets))
            val summary = sheets.getValue("xl/worksheets/sheet1.xml")
            assertTrue(summary, summary.contains("G1  Total sales, including GST") && summary.contains("<v>${quarter.g1}.00</v>"))
            assertTrue(sheets.getValue("xl/worksheets/sheet2.xml").contains("Clip-on microphone"))
            assertTrue(sheets.getValue("xl/worksheets/sheet3.xml").contains("Celtic harp"))
        }
    }

    /** The year's file and the quarter's file both say what an "Other" was, however it was typed each time. */
    @Test fun whatTheHarpistCalledAnOtherIsInBothFiles() {
        val quarter = Quarter(year, 2)
        val day = quarter.firstDay
        val data = HarpyData(
            settings = Settings(gstRegistered = true),
            otherIncome = listOf(OtherIncome(1, day, OtherIncomeKind.OTHER, "Studio", 40_000, otherKind = "Arranging"), OtherIncome(2, day + 1, OtherIncomeKind.OTHER, "Studio", 10_000, otherKind = "arranging")),
            expenses = listOf(
                Expense(1, day, "Ute Hire Co", ExpenseCategory.OTHER, 20_000, otherCategory = "Harp transport"), Expense(2, day + 1, "Ute Hire Co", ExpenseCategory.OTHER, 5_000, otherCategory = "harp transport"),
                Expense(3, day, "Shop", ExpenseCategory.OTHER, 1_000),
            ),
            equipment = listOf(Equipment(1, kind = EquipmentKind.OTHER, boughtDate = day, amountCents = 9_000, otherKind = "Tuning lamp")),
            homeHours = listOf(HomeHours(1, day, 60, HomeWork.OTHER, otherWork = "Photos")),
        )
        val tax = data.taxYear(year)
        val bas = data.basQuarters(year, today).single { it.quarter == quarter }
        assertEquals(mapOf("Events" to 0L, "Lessons" to 0L, "Arranging" to 50_000L), tax.document(data.settings, today).sections.first().lines.dropLast(1).associate { it.label to it.cents })
        val sections = QuarterRecords(tax, bas).document(data.settings, today).sections.associate { section -> section.title to section.lines.map { it.label to it.cents } }
        assertEquals(listOf("Arranging" to 50_000L), sections.getValue("Money received, including GST").dropLast(1))
        assertEquals(listOf("Harp transport" to 25_000L, "Other" to 1_000L, "Harps and equipment" to 9_000L), sections.getValue("Money paid, including GST").dropLast(1))
        val book = ZipFile(export(data)).use { sheets(it.read("Tax records 2026-27.xlsx")) }.values.joinToString()
        listOf("Arranging", "Harp transport", "Tuning lamp", "Photos").forEach { assertTrue(it, book.contains(">$it<")) }
        val lists = QuarterRecords(tax, bas).let { it.received().rows + it.paid(FiledReceipts(it.expenses.map(::purchaseOf) + it.bought.map(::purchaseOf), { name -> File(receipts, name) }, inPdf = true)).rows }.flatten().filterIsInstance<Cell.Text>().map { it.text }
        listOf("Arranging", "Harp transport", "Tuning lamp").forEach { assertTrue(it, it in lists) }
    }

    @Test fun aLongListRunsOnToMorePages() {
        val equipment = List(60) { Equipment(it + 1L, name = "Item $it with a name so long that it has to wrap on to a second line of the summary page, because it lists every last part of the set", boughtDate = today, amountCents = 10_000) }
        export(HarpyData(equipment = equipment))
        ShadowPdf.savePages("tax-pdf-long")
        assertEquals(3, ShadowPdf.sizes.count { it == "595x842" })
        assertTrue("${ShadowPdf.sizes}", ShadowPdf.sizes.count { it == "842x595" } in 4..8)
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
        val sheets = ZipFile(export(TaxSample.create(today, registered = true))).use { sheets(it.read("Tax records 2026-27.xlsx")) }
        assertEquals(listOf("Summary", "Tax return", "Income", "Running costs", "Equipment", "BAS", "Trips"), sheetNames(sheets))
        val equipment = sheets.getValue("xl/worksheets/sheet5.xml")
        assertTrue(equipment, equipment.contains("Not claimed, because it was first used before July 2023"))
        assertTrue(equipment, equipment.contains("Photo missing"))
        assertTrue(sheets.getValue("xl/worksheets/sheet6.xml").contains("October to December 2026"))
    }

    /** A trip's kilometres are the whole drive already, so a return trip is never doubled again. */
    @Test fun returnTripsAreCountedOnce() {
        val data = TaxSample.create(today)
        val tax = data.taxYear(year)
        val sheets = ZipFile(export(data)).use { sheets(it.read("Tax records 2026-27.xlsx")) }
        val trips = sheets.getValue("xl/worksheets/sheet${sheetNames(sheets).indexOf("Trips") + 1}.xml")
        val rows = Regex("<row .*?</row>").findAll(trips).map { row -> Regex("<(?:t|v)[^>]*>([^<]*)</").findAll(row.value).map { it.groupValues[1] }.toList() }.toList()
        assertEquals(listOf("Date", "Purpose", "From", "To", "Trip", "Car", "Total km"), rows.first())
        assertEquals(listOf("" to "21.5", "One way" to "840.0", "Return" to "38.4"), rows.drop(1).dropLast(1).map { it[it.size - 3] to it.last() })
        assertEquals("899.9", rows.last().last())
        assertEquals(8_999L, tax.trips.sumOf { it.kmTenths })
        assertEquals("the claim is the same as before anyone said which were return trips", data.copy(trips = data.trips.map { it.copy(returnTrip = null) }).taxYear(year).carCents, tax.carCents)
        assertEquals("21.5 + 38.4 km, and 840 km in the other car, at 91c", 5_451L + 76_440L, tax.carCents)
    }

    private fun sheets(book: ByteArray) = ZipInputStream(book.inputStream()).use { zip -> generateSequence { zip.nextEntry }.map { it.name to zip.readBytes().decodeToString() }.toMap() }
    private fun sheetNames(sheets: Map<String, String>) = Regex("<sheet name=\"([^\"]+)\"").findAll(sheets.getValue("xl/workbook.xml")).map { it.groupValues[1] }.toList()

    @Test fun aSavedNameCannotReachOutsideTheReceiptFolder() {
        File(folder.root, "secret.jpg").writeText("secret")
        val asked = mutableListOf<String>()
        val data = HarpyData(expenses = listOf(Expense(1, today, "../..", receiptFile = "../secret.jpg")))
        writeAccountantExport(File(folder.root, "x.zip"), data.taxYear(year), emptyList(), Settings(), today, { asked += it; File(folder.root, "none/$it") }) { TaxPdf(ByteArray(0)) }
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

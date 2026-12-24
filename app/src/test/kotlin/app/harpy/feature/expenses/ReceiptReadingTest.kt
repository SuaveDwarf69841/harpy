package app.harpy.feature.expenses

import app.harpy.data.ExpenseCategory
import app.harpy.platform.TextPiece
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Every shop, number and price here is made up. */
class ReceiptReadingTest {
    private val today = LocalDate.of(2026, 12, 24).toEpochDay()

    private fun read(receipt: String, vararg known: String) =
        readReceipt(receipt.trimIndent().lines().map { ReceiptRow(it) }, today, known.toList())

    private fun day(year: Int, month: Int, day: Int) = LocalDate.of(year, month, day).toEpochDay()

    @Test fun tillReceipt() = assertEquals(
        ReceiptFacts(4_785, day(2026, 12, 19), "Wattle Hardware", 435),
        read(
            """
            WATTLE HARDWARE
            12 Example St Perth WA 6000
            ABN 00 000 000 000   Ph 08 5550 0000
            TAX INVOICE
            19/12/2026 14:35  Reg 04
            Trolley straps 2 @ 12.95      25.90
            Moving blanket                21.95
            SUBTOTAL                      43.50
            GST                           4.35
            TOTAL                       ${'$'}47.85
            CASH                          50.00
            CHANGE                         2.15
            """,
        ),
    )

    @Test fun invoiceWithItsTotalUnderTheWord() = assertEquals(
        ReceiptFacts(123_450, day(2026, 11, 3), "Lark & Reed Harp Repairs", 11_223, ExpenseCategory.REPAIRS),
        read(
            """
            Tax invoice
            Lark & Reed Harp Repairs
            www.example.com
            Invoice date 3 November 2026   Due 17 November 2026
            Regulation and restringing   1,122.27
            GST 10%   112.23
            Total inc. GST
            ${'$'}1,234.50
            """,
        ),
    )

    @Test fun aPaidInvoiceIsNotFree() = assertEquals(24_000L, read("Total  \$240.00\nAmount paid  \$240.00\nBalance due  \$0.00").amountCents)

    @Test fun aSurchargeIsPartOfThePrice() = assertEquals(10_150L, read("Total 100.00\nCard surcharge 1.50\nTotal charged 101.50").amountCents)

    @Test fun savingsPercentagesAndCashAreNotThePrice() {
        assertEquals(1_200L, read("Tuning key 15.00\nDiscount 20.00% -3.00\nTOTAL 12.00\nTotal savings 13.00\nCASH 20.00").amountCents)
        assertEquals(1_200L, read("Tuning key 12.00\nCash 20.00\nChange 8.00").amountCents)
        assertEquals(1_200L, read("Tuning key 12.00\nTotal discount\n3.00").amountCents)
    }

    @Test fun cardSlip() = assertEquals(
        ReceiptFacts(1_840, day(2026, 12, 24), "City Parking", category = ExpenseCategory.PARKING),
        read("CITY PARKING\nCUSTOMER COPY\n24DEC26 18:02\nVISA CREDIT 0000\nPURCHASE   AUD 18.40\nAPPROVED"),
    )

    @Test fun aReceiptWithNoTotalUsesItsLargestPrice() = assertEquals(6_250L, read("Gut string, 5th octave 62.50\nPostage 9.95").amountCents)

    @Test fun gstOnSomeItemsOnly() {
        assertEquals(321L, read("Total 50.00\nIncludes GST of 3.21").gstCents)
        assertEquals(0L, read("Total 50.00\nGST 0.00").gstCents)
        assertNull(read("Total 50.00").gstCents)
        assertEquals("a cent over is only rounding", 455L, read("Total 50.00\nGST 4.56").gstCents)
    }

    @Test fun dates() {
        fun on(text: String) = read(text).day
        val christmasEve = day(2026, 12, 24)
        listOf("24/12/26", "24-12-2026", "24.12.2026", "2026-12-24", "Thu 24 Dec 2026 09:15", "24th December, 2026", "December 24, 2026", "12/24/2026").forEach {
            assertEquals(it, christmasEve, on(it))
        }
        assertEquals("the day comes first in Australia", day(2026, 4, 3), on("03/04/2026"))
        assertEquals(day(2026, 12, 1), on("Due 20/12/2026\nInvoice date 01/12/2026"))
        assertNull("not here yet", on("25/12/2026"))
        assertNull("too long ago to be a purchase", on("24/12/1998"))
        assertNull(on("Call 08 5550 0000, open 9.00 to 5.30"))
        assertNull(on("31/02/2026"))
    }

    @Test fun aShopUsedBeforeIsFoundAnywhere() {
        val receipt = "SUPER SAVER\nThank you for shopping at HARP-STRINGS DIRECT\nTotal 10.00"
        assertEquals("Harp Strings Direct", read(receipt, "Post", "Harp Strings Direct").supplier)
        assertEquals("Super Saver", read(receipt, "Post").supplier)
        assertNull("part of another word", read("Total 10.00\nPostage 5.00", "Post").supplier)
    }

    @Test fun theTallestLineIsTheShop() {
        assertEquals("BIG Harp Co", readReceipt(listOf(ReceiptRow("Lic 88", 1f), ReceiptRow("Your local", 1f), ReceiptRow("BIG HARP CO", 3f), ReceiptRow("Total 5.00", 3f)), today).supplier)
        assertEquals("deJager Harps", read("deJager Harps\n5 Sample Rd").supplier)
    }

    @Test fun theCategoryIsOnlyGuessedWhenItIsClear() {
        assertEquals(ExpenseCategory.STRINGS, read("2nd octave gut string 38.00").category)
        assertNull(read("Gut strings 38.00\nInsurance 4.00").category)
        assertNull(read("Stringent terms apply").category)
        assertEquals("the size of a harp", ExpenseCategory.REPAIRS, read("Regulation, 47-string pedal harp 780.00").category)
        assertEquals(ExpenseCategory.STRINGS, read("5 strings 190.00").category)
    }

    @Test fun onlyEmptyFieldsAreFilledIn() {
        val read = ReceiptFacts(1_100, 5, "Shop", 100, ExpenseCategory.PHONE)
        assertEquals(read, read.toFill(null, supplierTouched = false, dayTouched = false, gstTouched = false, categoryTouched = false))
        assertEquals(listOf("amount", "date", "shop", "GST", "category"), read.names)
        assertEquals(ReceiptFacts(), read.toFill(900, supplierTouched = true, dayTouched = true, gstTouched = false, categoryTouched = true))
        assertEquals("GST belongs to the same price", 100L, read.toFill(1_100, supplierTouched = true, dayTouched = true, gstTouched = false, categoryTouched = true).gstCents)
    }

    @Test fun printedGstBecomesAnAnswer() {
        assertEquals(GstDraft(GstOnReceipt.ALL), GstDraft.printed(1_100, 99))
        assertEquals(GstDraft(GstOnReceipt.SOME, 40), GstDraft.printed(1_100, 40))
        assertEquals(GstDraft(GstOnReceipt.NONE), GstDraft.printed(1_100, 0))
    }

    @Test fun nothingReadableGivesNothing() = assertEquals(ReceiptFacts(), read("~~ .. ~~\n1234 5678\nTotal"))

    @Test fun columnsBecomeRows() {
        val pieces = listOf(
            TextPiece("TOTAL", 40f, 402f, 20f), TextPiece("Gut string", 40f, 300f, 20f), TextPiece("62.50", 500f, 306f, 18f),
            TextPiece("62.50", 498f, 396f, 22f), TextPiece("GST 5.68", 40f, 430f, 20f),
        )
        assertEquals(listOf("Gut string  62.50", "TOTAL  62.50", "GST 5.68"), rowsOf(pieces).map { it.text })
    }
}

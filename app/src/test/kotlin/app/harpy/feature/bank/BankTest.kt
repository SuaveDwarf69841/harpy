package app.harpy.feature.bank

import app.harpy.data.*
import app.harpy.domain.FinancialYear
import app.harpy.feature.invoices.KeptFee
import app.harpy.feature.invoices.keptExpense
import app.harpy.feature.invoices.keptText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Files laid out the way Australian banks do it. Every name and number in them is invented. */
class BankTest {
    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).toEpochDay()
    private fun read(text: String): BankFile.Read = readBankFile(text.trimIndent().toByteArray()) as BankFile.Read
    private fun lines(text: String) = read(text).lines.map { Triple(it.date, it.amountCents, it.description) }

    @Test fun noHeadingsWithABalance() = assertEquals(
        listOf(
            Triple(day(2026, 12, 3), -4_550L, "WATTLE STRINGS FREMANTLE WA AUS Card xx1234 Value Date: 01/12/2026"),
            Triple(day(2026, 12, 2), 65_000L, "Transfer from P Nair Wedding"),
            Triple(day(2026, 11, 30), -1_200L, "CITY PARKING PERTH"),
        ),
        lines(
            """
            03/12/2026,"-45.50","WATTLE STRINGS FREMANTLE WA AUS Card xx1234 Value Date: 01/12/2026","+1604.50"
            02/12/2026,"+650.00","Transfer from P Nair Wedding","+1650.00"
            30/11/2026,"-12.00","CITY PARKING PERTH","+1000.00"
            """,
        ),
    )

    @Test fun separateColumnsForInAndOut() = assertEquals(
        listOf(Triple(day(2026, 12, 3), -4_550L, "WATTLE STRINGS"), Triple(day(2026, 12, 2), 65_000L, "DEPOSIT P NAIR")),
        lines(
            """
            Bank Account,Date,Narrative,Debit Amount,Credit Amount,Balance,Categories,Serial
            000000000000,03/12/2026,"WATTLE STRINGS",45.50,,1604.50,PAYMENT,
            000000000000,02/12/2026,"DEPOSIT P NAIR",,650.00,1650.00,DEP,
            """,
        ),
    )

    @Test fun signedDebitsStillGoOut() = assertEquals(
        listOf(-4_550L, 65_000L),
        lines(
            """
            Date,Description,Credit,Debit,Balance
            03/12/2026,"Wattle Strings, Fremantle",,-45.50,1604.50
            02/12/2026,"P Nair",650.00,,1650.00
            """,
        ).map { it.second },
    )

    @Test fun oneAmountWithShortDatesAndExtraColumns() = assertEquals(
        listOf(Triple(day(2026, 12, 3), -4_550L, "WATTLE STRINGS FREMANTLE"), Triple(day(2026, 12, 2), 65_000L, "P NAIR")),
        lines(
            """
            Date,Amount,Account Number,,Transaction Type,Transaction Details,Balance,Category,Merchant Name
            03 Dec 26,-45.50,000000000,,EFTPOS DEBIT,WATTLE STRINGS FREMANTLE,1604.50,Shopping,Wattle Strings
            02 Dec 26,650.00,000000000,,INTER-BANK CREDIT,P NAIR,1650.00,Income,
            """,
        ),
    )

    @Test fun aColumnCanSayWhichWayTheMoneyWent() {
        val expected = listOf(Triple(day(2026, 12, 3), -4_500L, "STRINGS DIRECT"), Triple(day(2026, 12, 4), 48_000L, "HARBOUR VIEW"))
        assertEquals(expected, lines("""
            Date,Description,Amount,DR/CR,Balance
            03/12/2026,STRINGS DIRECT,45.00,DR,955.00
            04/12/2026,HARBOUR VIEW,480.00,CR,1435.00
        """))
        assertEquals("signs win when there are any", expected, lines("""
            Date,Description,Amount,Type
            03/12/2026,STRINGS DIRECT,-45.00,Debit
            04/12/2026,HARBOUR VIEW,480.00,Credit
        """))
    }

    @Test fun aTimeAndATimeZoneAfterTheDate() = assertEquals(
        listOf(Triple(day(2026, 12, 3), -4_550L, "Wattle Strings")),
        lines(
            """
            Time,BSB / Account Number,Transaction Type,Payee,Description,Category,Tags,Subtotal (AUD),Currency,Subtotal (Transaction Currency),Round Up (AUD),Total (AUD),Payment Method,Settled Date
            2026-12-03T14:05:11+08:00,000-000,Purchase,Wattle Strings,,Music,,-45.50,AUD,-45.50,,-45.50,Contactless,2026-12-04
            """,
        ),
    )

    @Test fun headingsBelowTheAccountDetails() = assertEquals(
        listOf(Triple(day(2026, 12, 13), 123_456L, "Harbour View Events"), Triple(day(2026, 1, 2), -1_000L, "Fee")),
        lines(
            """
            Account name:;Willow Harp
            Balance;1.234,00

            Date;Payee;Amount
            13-12-2026;Harbour View Events;"$1,234.56"
            2-1-2026;Fee;(10.00)
            """,
        ),
    )

    @Test fun dayComesBeforeMonthUnlessNothingFits() {
        assertEquals(day(2026, 4, 3), lines("Date,Amount,Description\n03/04/2026,-1.00,A\n05/04/2026,-1.00,B").first().first)
        assertEquals(day(2026, 3, 25), lines("Date,Amount,Description\n03/25/2026,-1.00,A\n03/26/2026,-1.00,B").first().first)
    }

    @Test fun amountsInEveryStyle() {
        val styles = mapOf("-45.00" to -4_500L, "(45.00)" to -4_500, "$1,234.50" to 123_450, "-$5" to -500, "$-5.1" to -510, "+12.30" to 1_230, "45.00 DR" to -4_500, "45.00 CR" to 4_500, "−3.20" to -320, "7.00-" to -700)
        styles.forEach { (text, cents) -> assertEquals(text, cents, parseBankAmount(text)) }
        listOf("", "12/03/2026", "abc", "1.234", "xx1234", "12 34").forEach { assertNull(it, parseBankAmount(it)) }
    }

    @Test fun whatCannotBeReadSaysWhy() {
        fun problem(bytes: ByteArray) = readBankFile(bytes)
        assertEquals(BankFile.Problem.PDF, problem("%PDF-1.7 ...".toByteArray()))
        assertEquals(BankFile.Problem.SPREADSHEET, problem("PK\u0003\u0004".toByteArray()))
        assertEquals(BankFile.Problem.EMPTY, problem(ByteArray(0)))
        assertEquals(BankFile.Problem.EMPTY, problem("Date,Amount,Description\n".toByteArray()))
        assertEquals(BankFile.Problem.NOT_FOUND, problem("Dear Willow,\nThank you, and see you soon.\n".toByteArray()))
        assertEquals(BankFile.Problem.TOO_BIG, problem(ByteArray(MOST_BYTES + 1)))
    }

    @Test fun oddRowsAreCountedAndOldCharactersSurvive() {
        val file = readBankFile("Date,Amount,Description\n3/12/2026,-4.50,Café Chérie\nTotal,,\n4/12/2026,-6.00,\"Two\nlines \"\"quoted\"\"\"\n".toByteArray(charset("windows-1252"))) as BankFile.Read
        assertEquals(1, file.skipped)
        assertEquals(listOf("Café Chérie", "Two lines \"quoted\""), file.lines.map { it.description })
    }

    private val today = day(2026, 12, 20)
    private val year = FinancialYear.of(today)
    private fun line(id: Long, date: Long, cents: Long, text: String = "Shop", answer: BankLineAnswer = BankLineAnswer.NONE) = BankLine(id, date, text, cents, answer)

    @Test fun eachRecordExplainsOneLineAndTheNearestWins() {
        val data = HarpyData(
            expenses = listOf(Expense(1, today - 10, "Strings", amountCents = 4_550), Expense(2, today - 3, "Strings", amountCents = 4_550), Expense(3, today - 5, "Not on it", amountCents = 999)),
            bankLines = listOf(line(1, today, -4_550), line(2, today - 9, -4_550), line(3, today - 1, -4_550), line(4, today - 10, 4_550), line(5, today - 6, -2_000)),
        )
        val check = data.bankCheck(year)
        assertEquals(2, check.matched)
        assertEquals("line 3 is nearer to the second purchase", listOf(1L, 4L, 5L), check.toCheck.map { it.id }.sorted())
        assertEquals(listOf("Not on it"), check.notOnStatement.map { it.title })
        assertEquals("3 lines aren't in Harpy yet", check.summary())
    }

    @Test fun everyKindOfMoneyIsCompared() {
        val data = HarpyData(
            clients = listOf(Client(1, "Ana")), invoices = listOf(Invoice(1, number = "INV-0001", clientId = 1, issueDate = today - 20, dueDate = today)),
            payments = listOf(Payment(1, 1, today - 8, 30_000), Payment(2, 1, today - 7, 20_000, "Cash")),
            otherIncome = listOf(OtherIncome(1, today - 6, amountCents = 5_000)), expenses = listOf(Expense(1, today - 5, amountCents = 1_000)),
            equipment = listOf(Equipment(1, name = "Amp", boughtDate = today - 4, amountCents = 60_000, soldDate = today - 3, soldCents = 40_000)),
            bankLines = listOf(line(1, today - 8, 30_000), line(2, today - 6, 5_000), line(3, today - 5, -1_000), line(4, today - 2, -60_000), line(5, today - 2, 40_000)),
        )
        val check = data.bankCheck(year)
        assertEquals(5, check.matched)
        assertTrue("cash never reaches the bank", check.notOnStatement.isEmpty())
        assertEquals("Everything on it is accounted for", check.summary())
    }

    @Test fun aSecondFileOnlyAddsWhatIsNew() {
        val file = listOf(FileLine(today, "Coffee", -450), FileLine(today, "Coffee", -450), FileLine(today - 1, "Groceries 12", -9_000), FileLine(today - 1, "Strings", -4_550))
        val have = listOf(
            line(1, today, -450, "Coffee"), line(2, today - 30, -8_000, "Groceries 7", BankLineAnswer.NOT_BUSINESS),
        )
        val new = HarpyData(bankLines = have).newLines(file, loadedAt = 5)
        assertEquals(listOf("Coffee", "Groceries 12", "Strings"), new.map { it.description })
        assertEquals("a place that was never business stays that way", listOf(BankLineAnswer.NONE, BankLineAnswer.NOT_BUSINESS, BankLineAnswer.NONE), new.map { it.answer })
    }

    @Test fun placesAreNamedForPeople() {
        assertEquals("Wattle Grocer Perth", placeName("WATTLE GROCER 1234 PERTH WA AUS Card xx1234 Value Date: 01/12/2026"))
        assertEquals(placeKey("WATTLE GROCER 1234 PERTH"), placeKey("Wattle Grocer 88 Fremantle Card xx1"))
        assertEquals("1234567", placeName("1234567"))
        assertEquals("No description", placeName(" "))
        val groups = listOf(line(1, today, -1, "GROCER 1"), line(2, today - 1, -2, "CAFE"), line(3, today - 2, -3, "GROCER 2")).byPlace()
        assertEquals(listOf("Grocer" to 2, "Cafe" to 1), groups.map { it.name to it.lines.size })
    }

    @Test fun aRefundIsNotLumpedInWithWhatWasPaid() {
        val groups = listOf(line(1, 100, -4_500, "STRINGS DIRECT"), line(2, 101, -4_500, "STRINGS DIRECT"), line(3, 102, 4_500, "STRINGS DIRECT")).byPlace()
        assertEquals(listOf(listOf(1L, 2L), listOf(3L)), groups.map { group -> group.lines.map { it.id } })
    }

    @Test fun aCostStartsAsWhatItWasLastTime() {
        val data = HarpyData(expenses = listOf(Expense(1, today - 40, "Wattle Mobile", ExpenseCategory.PHONE, 6_000, businessPercent = 40)))
        fun guess(text: String) = line(1, today, -6_000, text).let { data.supplierOn(it) to data.categoryOn(it) }
        assertEquals("Wattle Mobile" to ExpenseCategory.PHONE, guess("DIRECT DEBIT WATTLE MOBILE 123456"))
        assertEquals("City Parking" to ExpenseCategory.PARKING, guess("CITY PARKING"))
        assertEquals("Corner Shop" to ExpenseCategory.OTHER, guess("CORNER SHOP"))
    }

    @Test fun moneyInSuggestsTheInvoiceItPays() {
        fun invoice(id: Long, client: Long) = Invoice(id, number = "INV-000$id", clientId = client, issueDate = today - 10, dueDate = today + 4, status = DocumentStatus.SENT, depositCents = if (id == 3L) 20_000 else 0, depositDueDate = today - 1)
        val data = HarpyData(
            clients = listOf(Client(1, "Ana Reyes"), Client(2, "Priya Nair")), invoices = listOf(invoice(1, 1), invoice(2, 2), invoice(3, 1)),
            invoiceLines = listOf(InvoiceLine(1, 1, unitCents = 50_000), InvoiceLine(2, 2, unitCents = 50_000), InvoiceLine(3, 3, unitCents = 90_000)),
        )
        assertEquals(listOf(2L, 1L), data.invoicesPaidBy(line(1, today, 50_000, "TRANSFER NAIR"), today).map { it.invoice.id })
        assertEquals(listOf(3L), data.invoicesPaidBy(line(1, today, 20_000), today).map { it.invoice.id })
        val business = data.copy(clients = listOf(Client(1, "Ana Reyes", businessName = "Wattle Weddings Pty Ltd"), Client(2, "Priya Nair")))
        assertEquals("the business paid", 1L, business.invoicesPaidBy(line(1, today, 50_000, "WATTLE WEDDINGS"), today).first().invoice.id)
        assertEquals("another business did", data.invoicesPaidBy(line(1, today, 50_000), today).map { it.invoice.id }, business.invoicesPaidBy(line(1, today, 50_000, "GUM TREE PTY LTD"), today).map { it.invoice.id })
        val groom = data.copy(clientContacts = listOf(ClientContact(1, 1, "Sam Lee", "Groom"), ClientContact(2, 2, role = "Work", phone = "08 5550 0001")))
        assertEquals("the groom paid", 1L, groom.invoicesPaidBy(line(1, today, 50_000, "TRANSFER S LEE"), today).first().invoice.id)
        assertEquals("what a number is for isn't a name", data.invoicesPaidBy(line(1, today, 50_000), today).map { it.invoice.id }, groom.invoicesPaidBy(line(1, today, 50_000, "WORK DO"), today).map { it.invoice.id })
        assertTrue(data.invoicesPaidBy(line(1, today, -50_000), today).isEmpty())
        val (first, last) = data.invoicesPaidBy(line(1, today, 50_000), today).map { it.invoice.id }
        val short = data.copy(invoices = data.invoices.map { if (it.id == last) it.copy(number = "14") else it })
        assertEquals("a date isn't an invoice number", first, short.invoicesPaidBy(line(1, today, 50_000, "TRANSFER 14/09"), today).first().invoice.id)
        assertEquals(last, short.invoicesPaidBy(line(1, today, 50_000, "HARP INVOICE 14"), today).first().invoice.id)
    }

    @Test fun aCommissionTheAgencyKeptNeverReachedTheBank() {
        val invoice = Invoice(1, number = "INV-0001", clientId = 1, issueDate = today - 10, dueDate = today + 4, status = DocumentStatus.SENT)
        val data = HarpyData(
            clients = listOf(Client(1, "Willow Events")), invoices = listOf(invoice), invoiceLines = listOf(InvoiceLine(1, 1, unitCents = 100_000)),
            bankLines = listOf(line(1, today - 2, 85_000, "TRANSFER WILLOW EVENTS")),
        )
        assertEquals(listOf(1L), data.invoicesPartPaidBy(data.bankLines.single(), today).map { it.invoice.id })
        assertTrue("it doesn't say who", data.invoicesPartPaidBy(line(2, today, 85_000), today).isEmpty())
        assertTrue("too little to be all but a fee", data.invoicesPartPaidBy(line(2, today, 20_000, "WILLOW EVENTS"), today).isEmpty())

        val payment = Payment(5, 1, today - 2, 100_000)
        val kept = data.keptExpense(payment, 15_000, KeptFee.COMMISSION, " Willow Events ").copy(id = 7)
        val after = data.copy(payments = listOf(payment), expenses = listOf(kept))
        val check = after.bankCheck(year)
        assertEquals(1, check.matched)
        assertTrue("${check.notOnStatement}", check.notOnStatement.isEmpty())
        assertEquals("\$150.00 kept by Willow Events", after.keptText(payment))
        assertEquals("one that stands on its own went through the bank", 2, after.copy(expenses = listOf(kept.copy(notes = ""))).bankCheck(year).notOnStatement.size)
    }

    @Test fun severalLinesBecomeExpensesLikeTheLastOne() {
        val lines = listOf(line(1, today, -11_000, "WATTLE STUDIO PERTH"), line(2, today - 30, -5_501, "WATTLE STUDIO PERTH"))
        val data = HarpyData(expenses = listOf(Expense(1, today - 60, "Wattle Studio", ExpenseCategory.TRAINING, 11_000, businessPercent = 50, supplierAbn = "51824753556")), bankLines = lines)
        val like = data.usualExpense(lines.first())
        assertEquals(listOf("Wattle Studio", ExpenseCategory.TRAINING, 50, "51824753556"), listOf(like.supplier, like.category, like.businessPercent, like.supplierAbn))
        assertEquals(listOf(Triple(today, 11_000L, 500L), Triple(today - 30, 5_501L, 250L)), lines.toExpenses(like, gst = true).map { Triple(it.date, it.amountCents, it.gstCents) })
        assertEquals(listOf(0L, 0L), lines.toExpenses(like, gst = false).map { it.gstCents })
        val after = data.copy(expenses = data.expenses + lines.toExpenses(like, gst = false).mapIndexed { i, it -> it.copy(id = 10L + i) })
        assertEquals("each new expense explains its line", emptyList<BankLine>(), after.bankCheck(year).toCheck)
    }
}

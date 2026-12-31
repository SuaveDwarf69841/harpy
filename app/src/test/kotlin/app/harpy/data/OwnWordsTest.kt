package app.harpy.data

import app.harpy.domain.FinancialYear
import app.harpy.domain.asLongDate
import app.harpy.feature.bookings.runChange
import app.harpy.feature.bookings.what
import app.harpy.feature.bookings.withSameChange
import app.harpy.feature.expenses.otherCategoryOf
import app.harpy.feature.followups.detailsSubject
import app.harpy.feature.homehours.usualOtherWork
import app.harpy.feature.homehours.usualWork
import app.harpy.feature.invoices.forWhat
import app.harpy.feature.invoices.lineName
import app.harpy.feature.invoices.occasion
import app.harpy.feature.music.TagGroup
import app.harpy.feature.search.SearchIndex
import app.harpy.feature.tax.CategoryTotal
import app.harpy.feature.tax.SourceTotal
import app.harpy.feature.tax.returnLines
import app.harpy.feature.tax.taxYear
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** What the harpist typed after choosing "Other", everywhere that it is read back. */
class OwnWordsTest {
    private val year = FinancialYear(2027)
    private val day = LocalDate.of(2026, 9, 1).toEpochDay()
    private val session = Booking(1, type = BookingType.OTHER, clientId = 1, date = day, venue = "Studio 9", otherType = "recording session")
    private val data = HarpyData(clients = listOf(Client(1, "Mei Lin")), bookings = listOf(session))

    @Test fun theirWordsAreTheName() {
        assertEquals("Recording session", session.typeName)
        assertEquals("Harp transport", Expense(1, day, category = ExpenseCategory.OTHER, otherCategory = " harp transport ").categoryName)
        assertEquals("Tuner", Equipment(1, EquipmentKind.OTHER, "Clip-on", otherKind = "Tuner").kindName)
        assertEquals("Arranging", OtherIncome(1, day, OtherIncomeKind.OTHER, otherKind = "Arranging").kindName)
        assertEquals("Arranging", HomeHours(1, day, 60, HomeWork.OTHER, otherWork = "Arranging").workName)
        assertEquals("Wire-strung harp", HarpProfile(1, HarpType.OTHER, otherType = "wire-strung harp").typeName)
        assertEquals("a brand keeps its own capitals", "eBay sales", OtherIncome(1, day, OtherIncomeKind.OTHER, otherKind = "eBay sales").kindName)
    }

    @Test fun aBookingSaysWhichHarpItIsOn() {
        assertEquals(listOf("Pedal harp", "Lever harp", null), listOf(HarpType.PEDAL, HarpType.LEVER, null).map { session.copy(harp = it).harpName })
    }

    @Test fun withoutAnyItIsCalledWhatTheMenuCallsIt() {
        assertEquals("Other", Booking(1, type = BookingType.OTHER, date = day, otherType = "  ").typeName)
        assertEquals("Other", Expense(1, day, category = ExpenseCategory.OTHER).categoryName)
        assertEquals("Other income", OtherIncome(1, day, OtherIncomeKind.OTHER).kindName)
        assertEquals("Other work", HomeHours(1, day, 60, HomeWork.OTHER).workName)
        assertEquals("Other harp", HarpProfile(1, HarpType.OTHER).typeName)
    }

    @Test fun wordsLeftBehindByAnotherChoiceAreNeverRead() {
        assertEquals("Wedding", session.copy(type = BookingType.WEDDING).typeName)
        assertEquals("wedding", session.copy(type = BookingType.WEDDING).typeInSentence)
        assertEquals("Strings", Expense(1, day, category = ExpenseCategory.STRINGS, otherCategory = "harp transport").categoryName)
        assertEquals("", ownWords(false, "harp transport"))
    }

    private fun types(vararg names: String) = names.mapIndexed { i, name -> OwnBookingType(i + 1L, name, i) }

    @Test fun whatABookingCanBe() {
        val harpys = listOf("Wedding", "Event", "Funeral", "Lesson", "Other")
        assertEquals(harpys, emptyList<OwnBookingType>().typeChoices().map { it.name })
        assertEquals(harpys.dropLast(1) + listOf("Corporate event", "Party") + "Other", types("corporate event", "Party").typeChoices().map { it.name })
        assertEquals("each name shows once", listOf("Corporate event"), types("corporate event", "Corporate Event ", "wedding", "OTHER", "").typeChoices().filter { it.isOwn }.map { it.name })
        val choices = types("recording session").typeChoices()
        assertEquals(TypeChoice(BookingType.OTHER, "recording session"), choices.choiceOf(session.copy(otherType = "Recording session")))
        assertEquals(TypeChoice(BookingType.OTHER), choices.choiceOf(session.copy(otherType = "rehearsal")))
        assertEquals(TypeChoice(BookingType.OTHER), choices.choiceOf(session.copy(otherType = "")))
        assertEquals("left behind by another choice", TypeChoice(BookingType.WEDDING), choices.choiceOf(session.copy(type = BookingType.WEDDING)))
        assertEquals("typed, not chosen", TypeChoice(BookingType.OTHER), choices.choiceOf(session.copy(otherType = "wedding")))
    }

    @Test fun onesInTheListAreNotOfferedAgain() {
        val typed = listOf("rehearsal", "Recording Session", "rehearsal", "event").mapIndexed { i, words -> session.copy(id = i + 2L, otherType = words) }
        assertEquals(listOf("rehearsal", "Recording Session"), data.copy(bookings = typed).pastBookingTypes())
        assertEquals(listOf("rehearsal"), data.copy(bookings = typed, ownBookingTypes = types("recording session")).pastBookingTypes())
    }

    @Test fun whatAClientCanAskFor() {
        fun own(vararg names: String) = names.mapIndexed { i, name -> OwnGenre(i + 1L, name, i) }
        assertEquals(GENRES, own().genreChoices())
        assertEquals("each name shows once", GENRES + listOf("Bossa nova", "K-pop"), own("Bossa nova", "bossa  Nova ", "JAZZ", "K-pop", "").genreChoices())
        assertEquals(listOf("Bossa nova", "R&B", "80s pop", ""), listOf(" bossa\n nova ", "R&B", "80s pop", "  ").map(::genreName))
        assertEquals("every one of them finds songs", emptyList<String>(), GENRES - TagGroup.MOOD.common.toSet())
        val asked = session.copy(genres = "Classical\nBossa nova")
        assertEquals(listOf("Classical", "Bossa nova") to "Classical, Bossa nova", asked.genreList to asked.genreNames)
        assertEquals(emptyList<String>() to "", session.genreList to session.genreNames)
    }

    @Test fun aBookingGoesByThemEverywhere() {
        val on = "on ${day.asLongDate()}"
        assertEquals("Recording session, Mei Lin", data.titleOf(session))
        assertEquals("Recording session $on at Studio 9", session.occasion())
        assertEquals(" for your recording session $on at Studio 9", session.forWhat())
        assertEquals("my booking for your recording session", data.what(session))
        assertEquals("Recording session $on", data.detailsSubject(session))
        assertEquals("Recording session, 2 hr", data.lineName(session))
        // Names that need a capital keep the one the harpist gave them.
        assertEquals(" for your Christmas party $on at Studio 9", session.copy(otherType = "Christmas party").forWhat())
    }

    @Test fun aBookingWithANameOfItsOwnStillGoesByThat() {
        val named = session.copy(title = "Album launch")
        assertEquals("Album launch", data.titleOf(named))
        assertEquals("my booking for Album launch", data.what(named))
        assertEquals(" for Album launch on ${day.asLongDate()} at Studio 9", named.forWhat())
    }

    @Test fun nothingChangesForTheRest() {
        val plain = session.copy(otherType = "")
        assertEquals("Performance on ${day.asLongDate()} at Studio 9", plain.occasion())
        assertEquals("my booking for your performance", data.what(plain))
        assertEquals("my booking for your wedding", data.what(plain.copy(type = BookingType.WEDDING, title = "Priya and Dev")))
        assertEquals("my booking for Spring fair", data.what(plain.copy(type = BookingType.EVENT, title = "Spring fair")))
    }

    @Test fun theRestOfARunTakesThemToo() {
        val run = (0L..2).map { session.copy(id = it + 1, date = day + 7 * it, seriesId = 1) }
        val after = run[0].copy(otherType = "rehearsal")
        assertEquals(2, run.runChange(run[0], after).count)
        assertEquals("rehearsal", run[1].withSameChange(run[0], after).otherType)
        assertEquals("Jazz", run[1].withSameChange(run[0], run[0].copy(genres = "Jazz")).genres)
        assertEquals("one with its own is left alone", "Folk", run[1].copy(genres = "Folk").withSameChange(run[0], run[0].copy(genres = "Jazz")).genres)
        // One that was already something else keeps its own type and words together.
        val wedding = run[1].copy(type = BookingType.WEDDING, otherType = "")
        assertEquals(wedding, wedding.withSameChange(run[0], after))
    }

    @Test fun eachKindOfExpenseHasItsOwnTotal() {
        fun other(id: Long, words: String, cents: Long) = Expense(id, day + id, "Shop $id", ExpenseCategory.OTHER, cents, otherCategory = words)
        val tax = data.copy(
            expenses = listOf(
                other(1, "", 1_000), other(2, "Harp transport", 20_000), other(3, "harp transport", 5_000), other(4, "Dry cleaning", 3_000),
                Expense(5, day, "Strings Direct", ExpenseCategory.STRINGS, 9_000),
            ),
            otherIncome = listOf(
                OtherIncome(1, day, OtherIncomeKind.OTHER, "Studio", 40_000, otherKind = "Arranging"), OtherIncome(2, day, OtherIncomeKind.OTHER, "Someone", 700),
                OtherIncome(3, day, OtherIncomeKind.TIPS, "Hotel", 5_000), OtherIncome(4, day + 1, OtherIncomeKind.OTHER, "Studio", 10_000, otherKind = "arranging"),
            ),
        ).taxYear(year)
        assertEquals(
            listOf(
                CategoryTotal(ExpenseCategory.STRINGS, 9_000, 1), CategoryTotal(ExpenseCategory.OTHER, 3_000, 1, "Dry cleaning"),
                CategoryTotal(ExpenseCategory.OTHER, 25_000, 2, "Harp transport"), CategoryTotal(ExpenseCategory.OTHER, 1_000, 1),
            ),
            tax.categories,
        )
        assertEquals("splitting them changes no figure", 38_000L, tax.expensesCents)
        assertEquals(listOf(SourceTotal("Tips", 5_000), SourceTotal("Arranging", 50_000), SourceTotal("Other income", 700)), tax.sources.filter { it.netCents != 0L })
        assertEquals(tax.incomeCents, tax.sources.sumOf { it.netCents })
        val lines = tax.returnLines()
        assertEquals(listOf("Dry cleaning", "Harp transport", "Other"), lines.costs.single { it.letter == "P" }.parts.map { it.label })
        assertEquals(tax.profitCents, lines.resultCents)
    }

    @Test fun searchFindsThem() {
        val all = data.copy(expenses = listOf(Expense(1, day, "Ute Hire Co", ExpenseCategory.OTHER, 20_000, otherCategory = "Harp transport")))
        val index = SearchIndex(all, day)
        assertEquals(listOf(1L), index.find("transport").expenses.map { it.id })
        assertEquals(listOf(1L), index.find("recording").bookings.map { it.id })
        // Kept when the booking has a name too, because then nothing else on its row says it.
        assertEquals(1, SearchIndex(data.copy(bookings = listOf(session.copy(title = "Album"))), day).find("recording").bookings.size)
        assertEquals(1, SearchIndex(data.copy(bookings = listOf(session.copy(genres = "Classical\nBossa nova"))), day).find("bossa studio").bookings.size)
    }

    @Test fun paymentsKeepOneColumn() {
        assertEquals("PayPal", otherMethod(" PayPal "))
        assertEquals("Cheque", otherMethod("cheque"))
        assertEquals("the bank check looks for exactly this", "Cash", otherMethod("cash"))
        assertEquals("Other", otherMethod(" "))
        fun payment(id: Long, method: String) = Payment(id, 1, day, 100, method)
        assertEquals(listOf("bank transfer", "other", "PayPal"), listOf("Bank transfer", "Other", "PayPal").map { payment(1, it).methodInSentence })
        val credit = payment(5, "Credit").copy(creditInvoiceId = 2)
        assertEquals(listOf("Cheque", "PayPal"), HarpyData(payments = listOf(payment(1, "Cash"), payment(2, "PayPal"), payment(3, "Other"), payment(4, "Cheque"), credit)).pastPaymentMethods())
    }

    @Test fun earlierWordsComeBackLatestFirst() {
        fun hours(id: Long, words: String, work: HomeWork = HomeWork.OTHER) = HomeHours(id, day, 60, work, otherWork = words)
        val hours = HarpyData(homeHours = listOf(hours(1, "Arranging"), hours(2, "Making recordings"), hours(3, "arranging")))
        assertEquals(listOf("arranging", "Making recordings"), hours.pastHomeWork())
        assertEquals(HomeWork.OTHER to "arranging", hours.usualWork() to hours.usualOtherWork())
        val teaching = hours.copy(homeHours = hours.homeHours + hours(4, "", HomeWork.TEACHING))
        assertEquals(HomeWork.TEACHING to "", teaching.usualWork() to teaching.usualOtherWork())
    }

    @Test fun aSupplierBringsItsWords() {
        val known = HarpyData(expenses = listOf(Expense(1, day, "Ute Hire Co", ExpenseCategory.OTHER, 20_000, otherCategory = "Harp transport"), Expense(2, day, "Strings Direct", ExpenseCategory.STRINGS)))
        assertEquals("Harp transport", known.otherCategoryOf("ute hire co "))
        assertEquals("", known.otherCategoryOf("Strings Direct"))
        assertEquals("", known.otherCategoryOf(null))
    }
}

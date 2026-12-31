package app.harpy.feature.invoices

import app.harpy.data.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Prices for each harp and for the PA, on bookings and on what is written for them. */
class PricesTest {
    private val today = LocalDate.of(2026, 12, 31).toEpochDay()
    private val ceremony = ServicePackage(1, "Ceremony", "Up to 1 hour").byHarp(65_000, 50_000)
    private val drinks = ServicePackage(2, "Drinks", "", 40_000)
    private val lesson = ServicePackage(3, "45 minute lesson").byHarp(null, 7_000)
    private val pa = ServicePackage(4, "PA system", "Speaker and stand", 15_000, isPa = true)
    private val wedding = Booking(7, type = BookingType.WEDDING, clientId = 1, date = today + 60, startMinute = 900, endMinute = 1020)
    private val data = HarpyData(clients = listOf(Client(1, "Priya")), bookings = listOf(wedding), packages = listOf(ceremony, drinks, lesson, pa))

    private fun HarpyData.with(booking: Booking) = copy(bookings = bookings.filter { it.id != booking.id } + booking)
    private fun HarpyData.price(name: String, on: HarpType? = null) = packages.pricesOn(on).first { it.name == name }
    private fun InvoiceForm.priced() = lines.map { it.description to it.cents }

    @Test fun aPackageCostsWhatItDoesOnTheHarp() {
        assertEquals(listOf(65_000L, 50_000L), HARPS.map(ceremony::priceOn))
        assertNull("nobody has said which harp", ceremony.priceOn(null))
        assertEquals("one price for both", listOf(40_000L, 40_000L, 40_000L), (HARPS + null).map(drinks::priceOn))
        assertNull("isn't offered on it", lesson.priceOn(HarpType.PEDAL))
        assertEquals("Pedal harp $650.00\nLever harp $500.00", ceremony.priceText())
        assertEquals("$400.00", drinks.priceText())
        assertEquals("Lever harp $70.00", lesson.priceText())
        assertEquals("changed on Harpy 1.24, which shows the first", listOf(70_000L, 50_000L), HARPS.map(ceremony.copy(priceCents = 70_000)::priceOn))
        assertEquals("and the only one", listOf(null, 8_000L), HARPS.map(lesson.copy(priceCents = 8_000)::priceOn))
        assertEquals("for Harpy 1.24, which only knows one", listOf(65_000L, 7_000L), listOf(ceremony.priceCents, lesson.priceCents))
    }

    @Test fun thePricesToChooseFromGoByTheHarp() {
        fun names(harp: HarpType?) = data.packagePrices(harp).map { "${it.name} ${it.cents / 100}" }
        assertEquals(listOf("Ceremony, pedal harp 650", "Ceremony, lever harp 500", "Drinks 400", "45 minute lesson, lever harp 70"), names(null))
        assertEquals(listOf("Ceremony, pedal harp 650", "Drinks 400"), names(HarpType.PEDAL))
        assertEquals(listOf("Ceremony, lever harp 500", "Drinks 400", "45 minute lesson, lever harp 70"), names(HarpType.LEVER))
    }

    @Test fun thePackageFillsInTheHarpAndTheFee() {
        val chosen = data.withPrice(wedding.copy(feeCents = 30_000, feeProposed = true), data.price("Ceremony, lever harp"))
        assertEquals(wedding.copy(harp = HarpType.LEVER, packageId = 1, feeCents = 50_000), chosen)
        assertEquals("it doesn't depend on the harp", wedding.copy(packageId = 2, feeCents = 40_000), data.withPrice(wedding, data.price("Drinks")))
        assertEquals("without the package there's no fee", wedding.copy(harp = HarpType.LEVER), data.withPrice(chosen, null))
        assertEquals("but one that was typed stays", wedding.copy(harp = HarpType.LEVER, feeCents = 45_000), data.withPrice(chosen.copy(feeCents = 45_000), null))
    }

    @Test fun changingTheHarpChangesTheFee() {
        val pedal = data.withPrice(wedding, data.price("Ceremony, pedal harp"))
        val lever = data.withHarp(pedal, HarpType.LEVER)
        assertEquals(wedding.copy(harp = HarpType.LEVER, packageId = 1, feeCents = 50_000), lever)
        assertEquals("and back", pedal, data.withHarp(lever, HarpType.PEDAL))
        assertEquals("a fee that the harpist agreed on stays", 60_000L, data.withHarp(pedal.copy(feeCents = 60_000), HarpType.LEVER).feeCents)
        assertEquals("no harp, no price", wedding, data.withHarp(pedal, null))
        assertEquals("no package", wedding.copy(harp = HarpType.PEDAL, feeCents = 60_000), data.withHarp(wedding.copy(feeCents = 60_000), HarpType.PEDAL))

        val taught = data.withPrice(wedding, data.price("45 minute lesson, lever harp"))
        assertEquals("it isn't offered on the other one", wedding.copy(harp = HarpType.PEDAL), data.withHarp(taught, HarpType.PEDAL))
        val either = data.withPrice(wedding.copy(harp = HarpType.PEDAL), data.price("Drinks"))
        assertEquals("the same on both", either.copy(harp = HarpType.LEVER), data.withHarp(either, HarpType.LEVER))
    }

    @Test fun thePaGoesOnTop() {
        val agreed = data.withPa(wedding.copy(harp = HarpType.PEDAL, packageId = 1, feeCents = 65_000), true)
        assertEquals(15_000L to 80_000L, agreed.paCents to agreed.agreedCents)
        assertEquals("Pedal harp and PA", agreed.whatItTakes())
        assertEquals("Ceremony $650.00, PA $150.00", data.feeDetail(agreed))
        assertEquals("Fee $650.00, PA $150.00\nQuoted by you", data.feeDetail(agreed.copy(packageId = null, status = BookingStatus.ENQUIRY)))
        assertEquals("Ceremony", data.feeDetail(agreed.copy(paCents = 0)))
        assertEquals("Fee", data.feeDetail(wedding.copy(feeCents = 65_000)))
        assertNull(data.withPa(agreed, false).paCents)
        assertNull("the fee is still to come", data.withPa(wedding, true).agreedCents)
        assertEquals("until it's on the price list, it's part of the fee", 0L, data.copy(packages = listOf(ceremony)).withPa(wedding, true).paCents)
        assertEquals(listOf("", "PA", "Lever harp"), listOf(wedding, wedding.copy(paCents = 0), wedding.copy(harp = HarpType.LEVER)).map { it.whatItTakes() })
    }

    @Test fun quotesAndInvoicesChargeForThePackageAndThePa() {
        val booked = data.with(wedding.copy(harp = HarpType.LEVER, packageId = 1, feeCents = 50_000, paCents = 15_000))
        for (quote in listOf(true, false)) {
            assertEquals(listOf("Ceremony, lever harp\nUp to 1 hour" to 50_000L, "PA system\nSpeaker and stand" to 15_000L), booked.newInvoiceForm(quote, 7, null, today).priced())
        }
        fun lines(change: Booking.() -> Booking) = data.with(wedding.change()).newInvoiceForm(true, 7, null, today).priced()
        assertEquals("for a fee of the harpist's own", listOf("Ceremony, lever harp\nUp to 1 hour" to 45_000L), lines { copy(harp = HarpType.LEVER, packageId = 1, feeCents = 45_000) })
        assertEquals("the harp makes no difference to the price", listOf("Drinks" to 40_000L), lines { copy(harp = HarpType.LEVER, packageId = 2, feeCents = 40_000) })
        assertEquals("part of the fee", listOf("Wedding, 2 hr" to 60_000L, "PA system, included\nSpeaker and stand" to 0L), lines { copy(feeCents = 60_000, paCents = 0) })
        assertEquals("the fee isn't settled", listOf("PA system\nSpeaker and stand" to 15_000L), lines { copy(paCents = 15_000) })
        val unlisted = data.copy(packages = emptyList()).with(wedding.copy(feeCents = 60_000, paCents = 12_000)).newInvoiceForm(true, 7, null, today)
        assertEquals("the harpist hasn't named it", listOf("Wedding, 2 hr" to 60_000L, "PA system" to 12_000L), unlisted.priced())
        assertNull("a PA for nothing is nothing to fix", lines { copy(feeCents = 60_000, paCents = 0) }.let { data.with(wedding.copy(feeCents = 60_000, paCents = 0)).newInvoiceForm(true, 7, null, today).problems().first })
    }

    @Test fun choosingAnotherBookingTakesItsPricesAlong() {
        val other = wedding.copy(id = 8, harp = HarpType.PEDAL, packageId = 2, feeCents = 40_000)
        val both = data.with(wedding.copy(harp = HarpType.LEVER, packageId = 1, feeCents = 50_000, paCents = 15_000)).with(other)
        val form = both.newInvoiceForm(false, 7, null, today)
        assertEquals(listOf("Drinks" to 40_000L), both.withBooking(form, other).priced())
        assertEquals(form.priced(), both.withBooking(both.withBooking(form, other), both.booking(7)).priced())
        assertEquals(emptyList<LineForm>(), both.withBooking(form, null).lines)
        val typed = form.editLine(form.lines.last().key) { copy(cents = 9_000) }
        assertEquals("the harpist's own price stays, and takes the place of the rest", listOf("PA system\nSpeaker and stand" to 9_000L), both.withBooking(typed, other).priced())
    }

    @Test fun thePriceListIsForTheHarpOfTheBooking() {
        val booked = data.with(wedding.copy(harp = HarpType.LEVER)).with(wedding.copy(id = 8, harp = HarpType.PEDAL)).with(wedding.copy(id = 9, harp = HarpType.PEDAL))
        fun names(form: InvoiceForm) = booked.pricesFor(form).map { it.name }
        assertEquals(listOf("Ceremony, lever harp", "Drinks", "45 minute lesson, lever harp", "PA system"), names(booked.newInvoiceForm(true, 7, null, today)))
        val all = listOf("Ceremony, pedal harp", "Ceremony, lever harp", "Drinks", "45 minute lesson, lever harp", "PA system")
        val blank = booked.newInvoiceForm(true, null, 1, today)
        assertEquals(all, names(blank))
        assertEquals("both harps", all, names(blank.copy(covers = listOf(7, 8))))
        assertEquals(listOf("Ceremony, pedal harp", "Drinks", "PA system"), names(blank.copy(covers = listOf(8, 9))))
    }

    @Test fun aPriceFromTheListFillsInTheLineThatNeedsOne() {
        val gigs = (1L..3L).map { Booking(it, "Harp in the lounge", BookingType.EVENT, clientId = 1, date = today + it, harp = HarpType.PEDAL) }
        val lounge = data.copy(bookings = gigs)
        val form = lounge.withBookings(lounge.newInvoiceForm(true, null, 1, today), gigs)
        assertEquals(0L, form.lines.single().cents)
        val withPa = form.add(lounge.price("PA system"))
        assertEquals("the PA isn't what they were asked to pay for the music", listOf(0L, 15_000L), withPa.lines.map { it.cents })
        assertEquals(listOf(65_000L to 3, 15_000L to 1), withPa.add(lounge.price("Ceremony, pedal harp")).lines.map { it.cents to it.quantity })
    }

    @Test fun severalBookingsShareALineForThePa() {
        fun gig(id: Long, pa: Long?) = Booking(id, "Harp in the lounge", BookingType.EVENT, clientId = 1, date = today + id, harp = HarpType.PEDAL, feeCents = 30_000, paCents = pa)
        fun bill(vararg pas: Long?) = data.copy(bookings = pas.mapIndexed { i, pa -> gig(i + 1L, pa) }).run { this to withBookings(newInvoiceForm(false, null, 1, today), bookings) }
        fun InvoiceForm.counted() = lines.map { Triple(it.description.firstLine(), it.quantity, it.cents) }
        val lounge = Triple("Harp in the lounge, 2 hr", 3, 30_000L)
        assertEquals(listOf(lounge, Triple("PA system", 3, 15_000L)), bill(15_000, 15_000, 15_000).second.counted())
        assertEquals("only one of them needs it", listOf(lounge, Triple("PA system", 1, 15_000L)), bill(null, 15_000, null).second.counted())
        assertEquals(listOf(lounge, Triple("PA system", 2, 15_000L), Triple("PA system, included", 1, 0L)), bill(15_000, 0, 15_000).second.counted())

        val (three, form) = bill(15_000, 15_000, 15_000)
        val two = three.withBookings(form, three.bookings.take(2))
        assertEquals("one comes off", listOf(2 to 30_000L, 2 to 15_000L), two.lines.map { it.quantity to it.cents })
        assertEquals("and goes on again", form.savedLines(), three.withBookings(two, three.bookings).savedLines())
        val typed = form.editLine(form.lines.last().key) { copy(cents = 9_000) }
        assertEquals("the harpist's own price for it stays as it is", listOf(2 to 30_000L, 3 to 9_000L), three.withBookings(typed, three.bookings.take(2)).lines.map { it.quantity to it.cents })

        val invoice = form.savedInvoice().copy(id = 5, number = "INV-0005")
        val stored = three.copy(invoices = listOf(invoice), invoiceLines = form.savedLines().mapIndexed { i, line -> line.copy(id = i + 1L, invoiceId = 5, position = i) }, invoiceBookings = three.bookings.map { InvoiceBooking(5, it.id) })
        assertEquals("known again when it's opened later", listOf("Harp in the lounge, 2 hr", ""), stored.invoiceFormFor(invoice).lines.map { it.group })
    }

    @Test fun lessonsAreChargedForTheHarpTheyAreOn() {
        fun lesson(harp: HarpType?) = data.copy(bookings = listOf(Booking(1, type = BookingType.LESSON, clientId = 1, date = today, harp = harp))).run { newInvoiceForm(false, 1, null, today).lines.single().cents }
        assertEquals(listOf(7_000L, 0L, 0L), listOf(HarpType.LEVER, HarpType.PEDAL, null).map(::lesson))
    }

    @Test fun thePaIsNotAPackageForLessons() {
        val list = listOf(ServicePackage(1, "Lesson, 45 minutes", "", 7_000), ServicePackage(2, "PA for a lesson", "", 2_000, isPa = true))
        val billed = data.copy(packages = list, bookings = listOf(Booking(1, type = BookingType.LESSON, clientId = 1, date = today)))
        assertEquals(7_000L, billed.newInvoiceForm(false, 1, null, today).lines.single().cents)
        assertFalse(list[1] in billed.packagePrices(null).map { it.item })
        assertTrue(billed.pa() == list[1])
    }
}

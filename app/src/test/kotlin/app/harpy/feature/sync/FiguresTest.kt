package app.harpy.feature.sync

import androidx.test.core.app.ApplicationProvider
import app.harpy.SampleData
import app.harpy.TestHarpyApp
import app.harpy.data.*
import app.harpy.domain.*
import app.harpy.feature.bookings.*
import app.harpy.feature.clients.allBookingsOf
import app.harpy.feature.clients.canDeleteClient
import app.harpy.feature.clients.emailsOf
import app.harpy.feature.clients.foundBy
import app.harpy.feature.clients.greeted
import app.harpy.feature.clients.inOneLine
import app.harpy.feature.clients.invoicesOf
import app.harpy.feature.clients.madeOutToOthers
import app.harpy.feature.clients.matching
import app.harpy.feature.clients.nextBookingFor
import app.harpy.feature.clients.otherClient
import app.harpy.feature.clients.owedBy
import app.harpy.feature.clients.ownLines
import app.harpy.feature.clients.peopleFor
import app.harpy.feature.clients.phonesOf
import app.harpy.feature.clients.title
import app.harpy.feature.clients.together
import app.harpy.feature.clients.withContacts
import app.harpy.feature.contracts.*
import app.harpy.feature.expenses.*
import app.harpy.feature.followups.*
import app.harpy.feature.gigs.*
import app.harpy.feature.harps.*
import app.harpy.feature.homehours.lessonsToCount
import app.harpy.feature.homehours.usualMinutes
import app.harpy.feature.homehours.usualWork
import app.harpy.feature.invoices.*
import app.harpy.feature.maps.*
import app.harpy.feature.music.*
import app.harpy.feature.paper.Paper
import app.harpy.feature.reminders.*
import app.harpy.feature.settings.lowestNextNumber
import app.harpy.feature.tax.*
import app.harpy.insert
import java.io.File
import java.time.LocalDate
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Writes down what the phone makes of some made-up records: every sum, reminder, message and printed
 * page that the website works out for itself. web/test/figures.test.mjs makes sure that it gets the same.
 */
@RunWith(RobolectricTestRunner::class)
class FiguresTest {
    private val app: TestHarpyApp = ApplicationProvider.getApplicationContext()
    private val live get() = app.db.openHelper.writableDatabase
    private val shape = live.shape()

    @Test fun theWebsiteIsCheckedAgainstTheseFigures() = runBlocking {
        val day = LocalDate.of(2026, 12, 24).toEpochDay()
        val made = listOf(
            business("sample", day, 9 * 60, SampleData.create(day).withContracts(day).withContacts()),
            business("small business", day, 9 * 60, madeUp(1, day, Settings(paymentDetails = "BSB 000-000", travelFeeCentsPerKm = 95, defaultCar = "Outback", reviewLink = "https://example.com/review"))),
            business("registered for GST", LocalDate.of(2027, 2, 10).toEpochDay(), 14 * 60 + 20, madeUp(2, day + 48, Settings(abn = "51824753556", gstRegistered = true, depreciation = DepreciationRules.PRIME_COST, paymentTermDays = 7))),
            business("diminishing value", LocalDate.of(2026, 7, 3).toEpochDay(), 20 * 60, madeUp(3, day - 174, Settings(depreciation = DepreciationRules.DIMINISHING, travelFeeCentsPerKm = 150, paymentTermDays = 0))),
            business("school term", LocalDate.of(2027, 2, 8).toEpochDay(), 14 * 60, schoolTerm(LocalDate.of(2027, 2, 8).toEpochDay())),
            business("planning a gig", day, 9 * 60, SampleData.create(day).withGigs(day)),
            business("the day of a gig", day, 11 * 60, SampleData.create(day - 29).withGigs(day - 29).run { copy(gigTasks = gigTasks.filter { it.title != "Book the venue" }.mapIndexed { i, task -> if (i % 9 == 4) task.copy(state = GigTaskState.NOT_NEEDED) else task }) }),
        ).joinToString(",\n", "[\n", "\n]\n")
        val file = File("../web/test/figures.json")
        if (file.exists() && file.readText() == made) return@runBlocking
        File("build/figures.json").writeText(made)
        assertEquals("The figures changed. Copy app/build/figures.json to web/test/figures.json, then run npm test to see if the website gets the same.", "the same figures", "other figures")
    }

    private suspend fun business(name: String, today: Long, minute: Int, data: HarpyData): String {
        shape.tables.keys.reversed().forEach { live.execSQL("DELETE FROM `$it`") }
        live.execSQL("DELETE FROM sqlite_sequence")
        app.db.insert(data)
        app.db.run {
            data.sheets.forEach { music().save(it) }
            data.kmRates.forEach { tax().save(it) }
            data.taxYearDetails.forEach { tax().save(it) }
            data.followUps.forEach { followUps().save(it) }
            // Invoices got their numbers as they went in.
            load().fees().forEach { expenses().save(it) }
        }
        // A record's name on the website holds its number here, so that ties are settled the same way in both.
        val kept = shape.tables.filter { it.value.key == null }.flatMap { (table, _) ->
            live.query("SELECT id FROM `$table`").use { rows -> buildList { while (rows.moveToNext()) add(rows.getLong(0)) } }.map { "$table #${"%04d".format(it)}" to Kept(table, it, null) }
        }.toMap()
        val runs = data.bookings.mapNotNull { it.seriesId }.distinct().associateBy { "run #${"%04d".format(it)}" }
        val seen = live.read(shape, kept, runs, idFor = { it })
        val records = seen.local.map { (id, record) ->
            val starts = shape.tables.getValue(record.t).columns
            JsonArray(listOf(JsonPrimitive(record.t), JsonPrimitive(id), JsonObject(record.r.filter { (column, value) -> value != starts[column] })))
        }
        val figures = figures(app.db.load(), today, minute).map { (what, lines) -> "${JsonPrimitive(what)}:[\n${lines.joinToString(",\n") { JsonPrimitive(it).toString() }}\n]" }
        return "{\"name\":${JsonPrimitive(name)},\"today\":$today,\"minute\":$minute,\"records\":[\n${records.joinToString(",\n")}\n],\"figures\":{\n${figures.joinToString(",\n")}\n}}"
    }

    /** One line for each thing. The website's test makes the same lines, in the same order. */
    private fun figures(data: HarpyData, today: Long, minute: Int): Map<String, List<String>> = with(data) {
        val years = taxYears(today)
        val sums = invoices.map { summarise(it, today) }
        val now = today * 1440 + minute
        val made = linkedMapOf<String, List<String>>()
        fun line(vararg parts: Any?) = parts.joinToString(" | ") { if (it is List<*>) it.joinToString("; ") else it?.toString() ?: "-" }

        made["invoices"] = sums.map { s -> line(s.invoice.number, s.totalCents, s.gstCents, s.paidCents, s.owingCents, s.state, s.nextDue?.run { listOf(cents, date, isDeposit) }, forWhat(s.invoice), creditOn(s.invoice), isOverdrawn(s.invoice)) }
        made["unpaid"] = unpaidInvoices(today).map { line(it.invoice.number, reminderMessage(it, today)) }
        made["paper"] = invoices.map { line(shown(paperFor(it)), coverMessage(it, today)) }
        made["invoice email"] = invoices.filter { it.kind == DocumentKind.INVOICE }.flatMap { i ->
            listOf("[Event], [invoice number]: [total]. [what to pay]\n\n[what to pay]\n\n[invoice] is attached, [NAME].", "[what to pay] Thank you!\n[what to pay]").map { own -> copy(settings = settings.copy(invoiceEmail = own)).run { line(i.number, coverMessage(i, today)) } }
        } + listOf("Hi [name]", "Hi [Name], [amount] is due", "[]", "[a [name] b]").map { line(invoiceEmailProblem(it)) }
        made["receipts"] = payments.map { p -> line(p.id, creditLabel(p), receiptPaper(p)?.let(::shown), receiptMessage(p), setAsideFrom(p, today)?.run { listOf(taxCents, gstCents, totalCents) }) }
        made["credit"] = clients.map { c -> line(c.id, creditsFor(c.id).map { "${it.from.number} ${it.cents}" }) } +
            invoices.map { i -> line(i.number, creditsToUse(i).map { it.from.number }, placesForCredit(i).map { "${it.number} ${creditToMove(i, it)}" }) }
        made["clients"] = clients.map { c ->
            line(c.id, invoicesOf(c.id, today).map { it.number }, owedBy(c.id, today), usualIncome(c.id), quotable(c.id, today).map { it.id }, billable(c.id, today).map { it.id }, toBillNow(c.id, today).map { it.id })
        }
        made["contacts"] = clients.map { c ->
            val (phones, emails) = phonesOf(c) to emailsOf(c)
            line(
                c.id, (phones + emails).map { "${it.who} ${it.at} ${it.isOther}" }, listOf(phones.ownLines(), emails.ownLines()).map { it.replace("\n", " and ") }, emails.together().at,
                emails.map { it.greeted("${greeting(c)}\n\nSee you soon.", c).replace("\n\n", " ") }, peopleFor(c.id).map { it.title }, contactsOf(c.id).map { it.inOneLine },
            )
        } + listOf("", "sam", "GROOM", "lee tom", "5550", "(08) 5550 0003", "client4@", "work", "isla").map { text -> line(text, clients.matching(text, students, clientContacts).map { "${it.id} ${foundBy(it, text)?.id ?: "-"}" }) }
        made["months"] = years.map { y -> line(y.label, receivedByMonth(y).map { "${it.month.monthValue}/${it.month.year} ${it.cents}" }) }

        for (year in years) {
            val t = taxYear(year)
            val r = t.returnLines()
            made["tax ${year.label}"] = listOf(
                line(t.incomeCents, t.receivedCents, t.expensesCents, t.equipmentCents, t.equipmentIncomeCents, t.carCents, t.homeCents, t.profitCents, t.gstCollectedCents, t.gstPaidCents, t.hasGst, t.isEmpty, t.withoutReceipt),
                line("income", t.income.map { "${it.date} ${it.netCents} ${it.source} ${it.payer} ${it.method}" }),
                line("sources", t.sources.map { "${it.source} ${it.netCents}" }),
                line("categories", t.categories.map { "${it.name} ${it.netCents} ${it.count}" }),
                line("covered", t.coveredExpenses.map { it.id }),
                line("cars", t.carRate.run { "$cents $isOwn $confirmed" }, t.cars.map { "${it.car} ${it.drivenTenths} ${it.claimCents}" }),
                line("home", t.home.run { listOf(minutes, rate.cents, rate.isOwn, rate.confirmed, isClaimed, claimCents) }),
            ) + t.depreciation.items.map { line(it.item.name, it.openingCents, it.addedCents, it.soldForCents, it.claimCents, it.incomeCents, it.closingCents, it.missing) } +
                (r.income + r.costs).map { l -> line(l.letter, l.name, l.cents, l.parts.map { "${it.label} ${it.cents}" }) } + line("result", r.resultCents) +
                basQuarters(year, today).map { line(it.quarter.label, it.quarter.dueDay, it.g1, it.a1, it.b1, it.toPay) } +
                yearChecks(year, today, minute, today).filterNot { it.title in PHONE_ONLY }.map { line(it.state, it.title, it.detail.replace("the Tax tab", "the Tax page")) } +
                PurchaseGap.entries.map { gap -> line(gap, purchasesWith(gap, year).map { "${it.date} ${it.isEquipment} ${it.id}" }) } +
                line("lessons to count", lessonsToCount(year, today, minute).map { it.id })
        }
        made["ahead"] = listOf(
            line(gstTurnover(today)?.run { listOf(pastCents, bookedCents, reachedOn, highestCents, level, registerBy, startsOn) }),
            line(setAside(today).run { listOf(incomeTaxCents, alreadyPaidCents, gstCents, nextPercent, hasRates, stillToPayCents, totalCents, mayMissSales) }), line(basToLodge(today)?.quarter?.label),
        )
        made["attention"] = needsAttention(today, minute).map { line(it.title, it.detail, it.urgent) }
        made["follow up"] = toFollowUp(today).map { line(it.kind, it.recordId, it.title, it.detail, it.subject, it.message, it.doneUntil) } + toTell(today).map { line(it.client.id, it.changes.map { c -> c.booking.id }, it.subject, it.message) }
        made["lessons"] = lessonsToBill(today).map { line(it.client.id, it.lessons.map { l -> l.id }) } + line(lessonsWaiting(today).map { it.client.id }) + line(lessonsWithoutClient(today).map { it.id })

        made["bookings"] = bookings.map { b ->
            val block = b.timeBlock()
            line(b.id, titleOf(b), block.run { listOf(leave, arrive, start, end, home) }, b.playingTimes(), b.departure(today), b.occasion(), lineName(b), bookings.clashesWith(b).map { it.id }, needsInvoice(b), invoicesCovering(b.id).map { it.number })
        }
        made["days"] = bookings.map { b -> line(b.id, b.daySteps().map { "${it.at} ${it.label} ${it.length}" }, bookings.runOf(b).map { it.id }, packingProgress(b.id).run { "$packed $total" }, usualItemsMissing(b.id), contractFor(b.id)?.id) }
        made["messages"] = bookings.filter { it.date >= today }.flatMap { b -> listOf(now, b.timeBlock().leave - 30, b.timeBlock().leave + 50).flatMap { at -> readyMessages(b, at) }.distinct().map { line(b.id, it.label, it.detail, it.subject, it.text) } }
        made["types of booking"] = ownBookingTypes.typeChoices().let { choices -> choices.map { line(it.type, it.words, it.name) } + line(bookings.map { choices.choiceOf(it).name }) + line(pastBookingTypes()) }
        made["time off"] = timeOff.map { off -> line(off.id, bookingsIn(off, today, minute).map { it.id }, canPutBack(off, today, minute).map { it.id }, stillInvoiced(off, today).map { (b, i) -> "${b.id} ${i.map { it.number }}" }) }
        made["settling"] = bookings.map { line(it.id, toSettle(it, today).map { s -> "${s.what} ${s.document?.invoice?.number ?: s.contractId}" }) }
        made["moving"] = bookings.filter { it.date >= today && it.status != BookingStatus.CANCELLED }.map { b ->
            val change = followOn(listOf(b to b.copy(date = b.date + 7, startMinute = 11 * 60)), today)
            line(b.id, change.size, describe(change).replace("\n\n", " "), change.invoices.map { "${it.number} ${it.dueDate} ${it.depositDueDate}" }, change.contracts.map { it.clauses }, change.dates.map(::shown))
        }
        made["another venue"] = bookings.filter { it.returnKmTenths > 0 }.flatMap { b ->
            listOf(b.copy(returnKmTenths = b.returnKmTenths * 2 + 5), b.copy(returnKmTenths = 0), b.copy(date = b.date + 7, returnKmTenths = b.returnKmTenths + 130)).map { followOn(listOf(b to it), today) }.filter { it.travel.isNotEmpty() }
                .map { line(b.id, it.size, describe(it).replace("\n\n", " "), it.contracts.map { c -> c.clauses }, it.travel.map { form -> "${form.invoice.dueDate} ${shown(form)}" }) }
        }

        made["put right"] = bookings.filter { it.date < today && it.status != BookingStatus.CANCELLED }.mapNotNull { b ->
            val change = followOn(listOf(b to b.copy(date = b.date - 1, endMinute = b.endMinute + 15, venue = b.venue + " Hall", returnKmTenths = b.returnKmTenths + 20)), today)
            if (change.trips.isEmpty() && change.hours.isEmpty()) null
            else line(b.id, change.size, describe(change).replace("\n\n", " "), change.trips.map { "${it.id} ${it.date} ${it.toPlace} ${it.kmTenths}" }, change.hours.map { "${it.id} ${it.date} ${it.minutes}" })
        }
        made["booked and paid by"] = bookings.map { b -> line(b.id, b.payerId, b.contactId, b.isPaidByAnother, isForOthers(b), briefTitle(b)) } +
            clients.map { c -> line(c.id, allBookingsOf(c.id).map { "${it.id} ${otherClient(it, c.id)}" }, nextBookingFor(c.id, today, minute)?.id, canDeleteClient(c.id)) } +
            invoices.filter { it.kind == DocumentKind.QUOTE }.map { line(it.number, payerFor(it)?.id) } +
            bookings.filter { it.isPaidByAnother }.flatMap { b ->
                listOf(true, false).flatMap { quote -> listOf(null, b.clientId).distinct().map { newInvoiceForm(quote, null, it, today) } }.map { line(b.id, withBooking(it, b).invoice.clientId, withBookings(it, listOf(b)).invoice.clientId) }
            }
        made["other clients"] = bookings.filter { it.date >= today && it.status != BookingStatus.CANCELLED }.flatMap { b ->
            val other = clients[(b.id % clients.size).toInt()].id
            listOf(b.copy(clientId = other), b.copy(invoiceClientId = other), b.copy(clientId = other, invoiceClientId = b.contactId), b.copy(clientId = b.payerId, invoiceClientId = null)).map { after ->
                val run = listOf(b to after) + bookings.laterInRun(b).map { it to it.withSameChange(b, after) }
                line(b.id, run.drop(1).map { (_, now) -> "${now.clientId} ${now.invoiceClientId}" }, shownClients(followOn(run.take(1), today)), shownClients(followOn(run, today)))
            }
        }
        made["old prices"] = students.map { line(it.id, taughtAtOldPrice(it.copy(lessonCents = 9_900), today), taughtAtOldPrice(it, today)) }

        made["new invoices"] = bookings.filter { it.contactId != null }.flatMap { b -> listOf(true, false).map { quote -> line(b.id, shown(newInvoiceForm(quote, b.id, null, today))) } } +
            clients.map { line(it.id, shown(newInvoiceForm(false, null, it.id, today, toBill = true))) }
        made["paid by others"] = invoices.flatMap { i -> clients.take(5).map { c -> line(i.number, c.id, shown(withClient(invoiceFormFor(i), c.id)), goesToAnother(bookingsFor(i), c.id, "invoice")) } } +
            clients.map { c -> line(c.id, paysFor(c.id), madeOutToOthers(c.id).map { it.id }, bookingsToChoose(c.id, bookings.first().id).map { it.id }) }
        made["kept fees"] = payments.map { p -> line(p.id, keptText(p), keptFrom(p).map { it.id }) } +
            sums.filter { it.nextDue != null }.map { s -> line(s.invoice.number, listOf(1L, 2L, 3L, 5L, 9L).map { s.missingFrom(s.owingCents * it / 10) }, s.missingFrom(s.nextDue!!.cents - 1)) }
        made["edited invoices"] = invoices.map { i -> line(i.number, shown(invoiceFormFor(i)), shown(withDeposit(invoiceFormFor(i), true)), invoiceFormFor(i).problems().first) }
        made["sent before Harpy"] = bookings.filter { it.clientId != null }.take(12).flatMap { b -> listOf(true, false).map { quote -> newInvoiceForm(quote, b.id, null, today) } }.flatMap { listOf(it, withDeposit(it, true)) }
            .map { withIssueDate(it, today - 100) }.map { line(it.invoice.bookingId, it.invoice.dueDate, it.invoice.depositDueDate) } +
            invoices.take(12).map { i -> newInvoiceForm(false, null, i.clientId, today).edit { copy(number = i.number.lowercase() + " ") }.let { line(numberProblem(it), numberProblem(invoiceFormFor(i)), numberProblem(it.edit { copy(number = "") })) } }
        made["copied invoices"] = invoices.map { i -> (if (i.kind == DocumentKind.QUOTE) invoiceFromQuote(i, today) else repeatOf(i, today)).let { new -> line(i.number, about(new.invoice), new.lines.map { "${it.description} ${it.quantity} ${it.unitCents}" }) } }
        made["calls"] = invoices.map { i ->
            val copy = if (i.kind == DocumentKind.QUOTE) invoiceFromQuote(i, today) else repeatOf(i, today)
            line(i.number, i.callsText(), i.timesInSentence(), copy.invoice.workFacts().map { it.value }, starts(invoiceFormFor(i)))
        } + bookings.filter { it.clientId != null }.map { line(it.id, starts(newInvoiceForm(false, it.id, null, today))) } + clients.map { line(it.id, starts(newInvoiceForm(false, null, it.id, today, toBill = true))) }
        made["numbers"] = DocumentKind.entries.map { line(it, lowestNextNumber(it)) }

        made["contracts"] = contracts.map { c -> line(c.id, shown(paperFor(c)), coverMessage(c), bookingsUnder(c).map { it.id }, missesDate(c, today), cancelledDates(c, today)) } +
            bookings.filter { it.contactId != null }.map { b -> newContract(b.id, null, today).let { line(b.id, it.kind, it.clauses) } }

        made["bills"] = billsDue(today).map { line(it.last.id, it.howOften.label, it.due) }
        made["suppliers"] = suppliers().map { line(it.supplier, usualShare(it.supplier), abnOf(it.supplier)) }
        made["visits"] = bookings.visits().filter { it.size > 1 }.map { visit -> line(visit.map { it.id }, visit.map { b -> sameDrive(b).size }) } +
            line(bookings.drivenKmTenths(), extraDrives(trips), extraDrives(bookings.map { b -> tripFrom(b).copy(kmTenths = 10) }), bookingsToDriveTo(today).map { it.id })
        made["terms"] = clients.map { c -> line(c.id, billable(c.id, today).byTerm().map { it.size }, newInvoiceForm(false, null, c.id, today, toBill = true).let { form -> alsoLastTime(form).map { "${it.description} ${it.cents}" } }) }
        made["trips"] = listOf(line(usualStart(), knownCars()), line(bookingsWithoutTrip(today).map { it.id }), line(startsLike("")), line(endsLike("", null)), line(pastTrips("").map { it.id })) +
            bookings.map { b -> tripFrom(b).run { line(b.id, date, purpose, fromPlace, toPlace, kmTenths, car, returnTrip) } } + trips.map { line(it.id, it.legTenths) }
        made["drives"] = listOf(line(driveStart())) + bookings.map { b ->
            val n = b.id.toInt()
            // The made-up ones hardly ever have an address.
            val typed = PlaceForm(b.copy(address = b.address.ifBlank { "$n Example Road,\nFremantle WA" }), Lookup(ownMinutes = n % 5 == 0, ownKm = n % 6 == 0)).typedAddress()
            val asked = typed.question(driveStart().ifEmpty { "Example Hall" }, needsDate = n % 4 == 0)!!
            val done = typed.answered(DriveAnswer(asked, if (n % 7 == 0) null else Drive(211 * n, 2_273 * n, traffic = n % 3 > 0, startUnsure = n % 11 == 0, endUnsure = n % 8 == 1)))
            line(b.id, asked.run { listOf(from, to, arrive) }, done.run { listOf(booking.travelMinutes, booking.returnKmTenths, differs, lookup.words()) }, asked.arrive?.let { leavingAt(it, 45, now) })
        }
        made["hours"] = listOf(line(usualWork(), HomeWork.entries.map { usualMinutes(it) }))
        made["harps"] = harps().map { h -> line(h.name, careJobs(h.id, today).map { "${it.job.title} ${it.text(today)} ${everyText(it.job.everyMonths)}" }) } + line(harpsSummary(today)) + careEntries.map { line(it.id, it.date.ago(today)) }
        made["set lists"] = bookings.map { line(it.id, setListSummary(it.id), setListText(it)) } + listOf(line(bookingsNeedingMusic(today).map { it.id }), line(earlierSetLists(today).map { it.id })) + songs.map { line(it.id, bookingsWith(it.id).map { b -> b.id }) }
        made["gigs"] = gigs.flatMap { gig ->
            val booking = booking(gig.bookingId)!!
            val jobs = tasksFor(gig.id).filter { it.daysBefore == 0 }
            fun needs(list: List<GearNeed>) = list.map { "${it.quantity} ${it.item} ${it.whose.joinToString(" and ")}" }
            listOf(
                line(gig.id, gig.kindName, gigProgress(gig.id).text, nextTaskText(gig, booking, today), tasksDue(gig, today + 3).map { it.id }, playersSummary(gig.id), soundSummary(gig.id), demosSummary(gig), countsSummary(gig)),
                line(timeline(gig).map { "${it.daysBefore} ${it.day} ${leadText(it.daysBefore)} ${dueText(it.day, today)} ${it.tasks.joinToString { task -> "${task.id}" }}" }, fittingIn(gig, today).map { "${it.key} ${it.value}" }),
                line(readyMinute(gig), dayPlan(gig).map { "${it.task.id} ${it.start} ${it.end}" }, dayPlan(gig).tooLate(readyMinute(gig)).map { it.task.id }, dayPlan(jobs, booking.startMinute - 90).map { "${it.task.id} ${it.start} ${it.end}" }),
                line(jobs.flatMap { job -> listOf(-1, 1).map { step -> jobs.moved(job, step)?.joinToString { "${it.id}" } ?: "no" } }),
                line(needs(gearNeeded(gig.id)), needs(gearMissing(gig.id)), techSpecs(gig, booking)),
                line(demosAt(gig).ready.map { it.id }, demosAt(gig).toMake, demoMessage(demos, gig), demoMessage(demosAt(gig).ready, null)),
            ) + CountSource.entries.map { source -> countsFrom(gig.id, source).let { days -> line(source, days.map { it.inWords }, source.measures.map { days.change(it) { day -> day.asShortDate(today) } }) } }
        }
        fun shown(tasks: List<GigTask>) = tasks.map { "${it.title} ${it.daysBefore} ${it.minutes} ${it.atMinute} ${it.alongside} ${it.state} ${it.part} ${it.position}" }
        made["new gigs"] = GigKind.entries.map { line(shown(usualTasks(it))) } + line(ownGear()) +
            listOf(GigKind.FOLK_IN_THE_YARD to "", GigKind.OTHER to "", GigKind.OTHER to "album launch").map { (kind, own) ->
                val form = newGig(kind, own, today)
                line(shown(startingTasks(kind, own)), form.gig.doorsMinute, form.gig.tickets, form.booking.run { listOf(title, startMinute, endMinute, venue, address, noCharge) })
            } + listOf(-3, 0, 1, 5, 7, 8, 30, 83, 84, 200).map { left -> line(left, fitted(usualTasks(GigKind.FOLK_IN_THE_YARD), left).map { it.daysBefore }) }
        made["links"] = listOf(line(listOf("", " facebook.com/events/1 ", "HTTPS://humanitix.com", "humanitix", "my gig.com", "https://a@b.com/x", "instagram.com/p/x?y=1#z", "http://x.y").map { webLink(it) ?: "no" }))
        made
    }

    private fun HarpyData.shownClients(change: FollowOn) =
        listOf(change.size, describe(change).replace("\n\n", " "), change.madeOut.map { (id, to) -> "$id ${to.id}" }.joinToString(), change.contracts.joinToString { "${it.clientId} ${it.clauses}" }).joinToString(" / ")

    private fun HarpyData.starts(form: InvoiceForm) = nextSet(form).let { listOf(likelyCall(form), likelySoundCheck(form), it.start, it.end) }

    private fun shown(paper: Paper) = listOf(
        paper.title, paper.subject, paper.fileName.removeSuffix(".pdf"), paper.brand.run { listOf(name, tagline) + details }.joinToString(", "), paper.numbered().joinToString(", ") { "${it.label} ${it.value} ${it.strong}" }, paper.client.joinToString(", "), paper.occasion + paper.work.joinToString("") { " [${it.label}: ${it.value}]" },
        paper.rows.joinToString(", ") { "${it.description} ${it.quantity} ${it.each} ${it.amount}" }, paper.totals.joinToString(", ") { "${it.label} ${it.value} ${it.strong}" },
        paper.sections.joinToString(", ") { "${it.heading}: ${it.text}" }, paper.signatures.joinToString(", ") { "${it.role} ${it.name} ${it.note} ${it.signature.strokes.size}" },
    )

    private fun about(i: Invoice) = listOf(i.kind, i.status, i.incomeType, i.clientId, i.bookingId, i.issueDate, i.dueDate, i.depositCents, i.depositDueDate, i.includesGst, i.notes, i.quoteId)
    private fun shown(form: InvoiceForm) = about(form.invoice).map { it ?: "-" } + form.lines.map { "${it.kind} ${it.description} ${it.quantity} ${it.cents} ${it.group}" } + "${form.asksDeposit} ${form.covers} ${form.depositPercent} ${form.totalCents}"
}

/** Backups and bank statements are only on the phone. */
private val PHONE_ONLY = setOf("Check your bank statement", "Backed up", "Make a backup")

/** A teacher's first week of term: a day at a school, a family with two children who hire a harp, and lessons already planned into next term. */
private fun schoolTerm(today: Long): HarpyData {
    val school = (0..3).map { Booking(it + 1L, type = BookingType.LESSON, clientId = 1, date = today - 3, startMinute = 540 + it * 45, endMinute = 570 + it * 45, venue = "Hillside College", returnKmTenths = 184, travelMinutes = 20) }
    val family = listOf(-49L, -42L, 0L, 7L, 14L, 70L, 77L).flatMapIndexed { i, days ->
        listOf(1L, 2L).map { child ->
            Booking(10L + i * 2 + child, type = BookingType.LESSON, clientId = 2, studentId = child, date = today + days, startMinute = if (child == 1L) 960 else 1005, endMinute = if (child == 1L) 1005 else 1035, address = "3 Sample St", returnKmTenths = 126, travelMinutes = 15)
        }
    }
    val evening = Booking(40, "Staff dinner", clientId = 1, date = today - 3, startMinute = 18 * 60, endMinute = 20 * 60, venue = "Hillside College", returnKmTenths = 184, travelMinutes = 20)
    return HarpyData(
        clients = listOf(Client(1, "Hillside College"), Client(2, "Beth Lowe"), Client(3, "Omar Aziz")),
        students = listOf(Student(1, 2, "Isla", lessonCents = 6_500), Student(2, 2, "Finn", lessonCents = 4_500)),
        bookings = school + evening + family + Booking(50, type = BookingType.LESSON, clientId = 3, date = today - 10, startMinute = 900, endMinute = 930) + Booking(51, type = BookingType.LESSON, clientId = 3, date = today - 10, startMinute = 930, endMinute = 960),
        invoices = listOf(
            Invoice(1, number = "INV-0001", status = DocumentStatus.SENT, incomeType = IncomeType.LESSONS, clientId = 2, issueDate = today - 41, dueDate = today - 27),
            Invoice(2, number = "INV-0002", status = DocumentStatus.SENT, incomeType = IncomeType.LESSONS, clientId = 3, issueDate = today - 1, dueDate = today + 13),
        ),
        invoiceLines = listOf(InvoiceLine(1, 1, "Harp lesson, Isla, 45 min", 2, 6_500), InvoiceLine(2, 1, "Harp hire", 1, 4_000), InvoiceLine(3, 2, "Harp hire, term 1", 3, 4_000)),
        invoiceBookings = listOf(InvoiceBooking(1, 11), InvoiceBooking(1, 13)),
        trips = school.map { Trip(it.id, it.date, "Harp lesson", toPlace = it.venue, kmTenths = it.returnKmTenths, bookingId = it.id) },
        settings = Settings(travelFeeCentsPerKm = 100),
    )
}

/** Calls and times on some of them: ones that start with the booking, one that goes past midnight, and ones that have nothing to do with it. */
private fun Invoice.withCalls(booking: Booking?): Invoice {
    val start = booking?.startMinute ?: 1_080
    val end = booking?.endMinute ?: 1_200
    return when (id % 5) {
        1L -> copy(rehearsals = 3, shows = 5).withSets(listOf(SetTime(start, end)))
        2L -> copy(shows = 1, callMinute = 990, soundCheckMinute = 1_020).withSets(listOf(SetTime(1_080, 1_125), SetTime(1_410, 15)))
        3L -> copy(otherCalls = 2, otherCallsName = if (id % 2 == 0L) "recording sessions" else "", callMinute = Math.floorMod(start - 60, 1_440), soundCheckMinute = start).withSets(listOf(SetTime(start, start + 20), SetTime(start + 30, end)))
        else -> this
    }
}

/** One student's lessons that somebody else pays for, bookings that one client made and another gets the invoice for, and a few where only the one who pays is known. */
private fun Booking.withPayer(): Booking = when {
    seriesId == 2L -> copy(invoiceClientId = 5)
    id % 10 == 0L -> copy(clientId = null, invoiceClientId = clientId)
    id % 3 == 0L -> copy(invoiceClientId = (id % 8 + 1).takeIf { it != clientId })
    else -> this
}

/** What an agency or a card reader took out of a few of the payments. */
private fun HarpyData.fees(): List<Expense> = payments.filter { it.amountCents > 5_000 && it.creditInvoiceId == null }.filterIndexed { i, _ -> i % 4 == 0 }
    .mapIndexed { i, p -> keptExpense(p, p.amountCents / 10, KeptFee.entries[i % 2], if (i % 3 == 0) "" else "Harp Agency") }

/** Whoever else there is to reach, and more numbers and emails of the clients' own. Some are only half filled in. */
private fun madeUpContacts() = listOf(
    ClientContact(1, 1, "Sam Lee", "Groom", "0400 000 010", "sam@example.com"), ClientContact(2, 1, role = "Work", phone = "08 5550 0001", position = 1),
    ClientContact(3, 2, role = "Work", phone = "08 5550 0003", email = "tom@work.example"), ClientContact(4, 2, "Ana Whitlam", phone = "0400 000 011", position = 2), ClientContact(5, 2, email = "tom@home.example", position = 1),
    ClientContact(6, 3, role = "The celebrant"), ClientContact(7, 4, "Lee Aziz", "Planner", email = "lee@example.com, office@example.com"), ClientContact(8, 6, phone = "0400 000 012"), ClientContact(9, 8, "Sam", "Mum"),
)

/** Two and a half years of a business that has a bit of everything in it, some of it odd. */
private fun madeUp(seed: Int, today: Long, settings: Settings): HarpyData = with(Random(seed)) {
    fun <T> some(vararg from: T): T = from.random(this)
    fun day(past: Int = 900, ahead: Int = 0) = today - past + nextInt(past + ahead + 1)
    fun cents(most: Int) = nextInt(most / 50) * 50L + some(0L, 0L, 0L, 7L, 25L)
    fun gst(cents: Long) = if (settings.gstRegistered && nextInt(4) > 0) (cents + 5) / 11 else if (nextInt(8) == 0) cents / 13 else 0L
    fun maybe(chance: Int) = nextInt(chance) == 0
    val names = listOf("Priya Nair", "Tom Whitlam", "Harbour View Events", "Noor Aziz", "Mia Chen", "", "Aoife O'Brien", "Sam")
    val clients = names.mapIndexed { i, name -> Client(i + 1L, name, email = if (i % 3 == 0) "" else "client$i@example.com", address = if (i % 2 == 0) "$i Example Street" else "", greetingName = if (i == 3) "Dr Aziz" else "") }.map {
        when (it.name) {
            "Mia Chen" -> it.copy(businessName = "Perth Events", abn = "10000000000", invoiceEmail = "accounts@example.com", invoiceAddress = "PO Box 1, Perth WA 6000")
            "Harbour View Events" -> it.copy(businessName = "Harbour View Events Pty Ltd")
            else -> it
        }
    }
    val students = listOf(Student(1, 2, "Isla", "Grade 2", lessonCents = 5_500), Student(2, 4, "Noor Aziz"), Student(3, 7, "Finn", lessonCents = 6_000), Student(4, 7, "Orla"))

    val bookings = mutableListOf<Booking>()
    for (student in students) for (week in -8..5) bookings += Booking(
        bookings.size + 1L, type = BookingType.LESSON, status = if (maybe(9)) BookingStatus.CANCELLED else if (week < 0 && maybe(2)) BookingStatus.COMPLETED else BookingStatus.CONFIRMED, clientId = if (student.id == 4L && week == -3) null else student.clientId,
        studentId = student.id.takeUnless { maybe(12) }, date = today + 7 * week + student.id, startMinute = 900 + 45 * student.id.toInt(), endMinute = 945 + 45 * student.id.toInt(), seriesId = student.id, noCharge = maybe(15), venue = if (student.id == 3L) "Finn's place" else "",
        feeCents = 7_000L.takeIf { student.id == 2L && week % 2 == 0 },
        travelMinutes = if (student.id == 3L) 20 else 0, address = if (student.id == 3L) "7 Example Road\nFremantle" else "", returnKmTenths = if (student.id == 3L) 124 else 0,
    )
    repeat(46) {
        val type = some(BookingType.WEDDING, BookingType.WEDDING, BookingType.EVENT, BookingType.FUNERAL, BookingType.OTHER)
        val date = if (it < 14) today - nextInt(45) else if (it < 32) today + nextInt(120) else day()
        val start = some(540, 660, 900, 1080, 1230)
        bookings += Booking(
            bookings.size + 1L, if (type == BookingType.EVENT || maybe(6)) some("Christmas in the atrium", "Garden party", "") else "", type,
            if (maybe(8)) BookingStatus.CANCELLED else if (date < today) some(BookingStatus.COMPLETED, BookingStatus.CONFIRMED) else some(BookingStatus.ENQUIRY, BookingStatus.CONFIRMED, BookingStatus.CONFIRMED),
            if (maybe(9)) null else nextLong(1, 9), date, start, (start + some(45, 60, 150, 240)) % 1440, some(0, 25, 45, 100), some(0, 30, 45), some("Sandalford Estate", "Harbour View Hotel", ""), if (maybe(3)) "" else "3210 West Swan Road, Caversham WA",
            some(0L, 620L, 384L, 55L), runningOrder = if (maybe(2)) "" else "3:00 pm prelude", dressCode = if (maybe(2)) "" else "Black formal", accessNotes = if (maybe(2)) "" else "Ask for Jo", tripSkipped = maybe(9), noCharge = maybe(15), addedOn = if (maybe(3)) null else date - nextInt(60),
            otherType = if (type == BookingType.OTHER && !maybe(3)) some("Recording session", "photo shoot") else "", seriesId = if (it in 14..17) 50 else null,
            feeCents = if (it % 3 == 0) null else 40_000L + it / 2 * 2_550, feeProposed = it % 4 == 0,
        )
    }

    if (seed == 3) bookings.replaceAll { it.withPayer() }

    val invoices = mutableListOf<Invoice>()
    val lines = mutableListOf<InvoiceLine>()
    val payments = mutableListOf<Payment>()
    val covers = mutableListOf<InvoiceBooking>()
    repeat(52) { n ->
        val quote = n % 3 == 1
        val booking = bookings.filter { it.clientId != null && it.type != BookingType.LESSON }.random(this).takeUnless { maybe(4) }
        val term = if (maybe(4)) bookings.filter { it.type == BookingType.LESSON && it.clientId != null }.random(this) else null
        val covered = term?.let { t -> bookings.filter { it.seriesId == t.seriesId && it.clientId == t.clientId && it.date in t.date..t.date + 21 } }.orEmpty()
        val issued = if (booking != null && maybe(2)) booking.date - nextInt(90) else day(past = if (n < 30) 120 else 800)
        val total = 20_000L + cents(180_000)
        // Now and then one goes to whoever booked after all.
        val client = (term ?: booking)?.let { if (quote) it.contactId else if (n % 5 == 0) it.clientId else it.payerId }
        val id = n + 1L
        invoices += Invoice(
            id, if (quote) DocumentKind.QUOTE else DocumentKind.INVOICE, (if (quote) DocumentKind.QUOTE else DocumentKind.INVOICE).number(n + 1),
            if (quote) some(DocumentStatus.SENT, DocumentStatus.SENT, DocumentStatus.ACCEPTED, DocumentStatus.DECLINED, DocumentStatus.DRAFT) else some(DocumentStatus.SENT, DocumentStatus.SENT, DocumentStatus.SENT, DocumentStatus.SENT, DocumentStatus.DRAFT, DocumentStatus.VOID),
            if (term != null || maybe(6)) IncomeType.LESSONS else IncomeType.EVENTS, client ?: nextLong(1, 9), if (term == null) booking?.id else null, issued, issued + some(0, 7, 14, 30, 60),
            depositCents = if (maybe(3)) total / 4 else 0, depositDueDate = if (maybe(2)) issued + 7 else null, includesGst = settings.gstRegistered && !maybe(6), notes = if (maybe(5)) " Thank you for having me. " else "",
            quoteId = if (!quote && n > 6 && maybe(5)) invoices.last { it.kind == DocumentKind.QUOTE }.id else null,
        )
        covered.forEach { covers += InvoiceBooking(id, it.id) }
        lines += InvoiceLine(lines.size + 1L, id, if (covered.isEmpty()) "Ceremony and drinks" else "Harp lesson, Isla, 45 min\n${covered.joinToString(", ") { it.date.asLongDate() }}", maxOf(1, covered.size), if (covered.isEmpty()) total else 5_500)
        if (maybe(3)) lines += InvoiceLine(lines.size + 1L, id, "Travel, 62 km", 1, 9_300, 1)
        if (maybe(5)) lines += InvoiceLine(lines.size + 1L, id, "Discount", 1, -2_500, 2)
        val owed = lines.filter { it.invoiceId == id }.sumOf { it.quantity * it.unitCents }
        if (!quote && invoices.last().status != DocumentStatus.DRAFT) {
            if (!maybe(3)) payments += Payment(payments.size + 1L, id, minOf(today, issued + nextInt(40)), some(owed, owed, owed / 4, owed / 3, owed + 5_000), some("Bank transfer", "Cash", "Other", ""))
            if (maybe(7)) payments += Payment(payments.size + 1L, id, minOf(today, issued + 45), some(-4_000L, 10_000L))
        }
    }
    // Credit that was moved from one invoice to another.
    for ((from, to) in invoices.filter { it.kind == DocumentKind.INVOICE && it.status == DocumentStatus.SENT }.groupBy { it.clientId }.values.filter { it.size > 1 }.take(3)) {
        payments += Payment(payments.size + 1L, from.id, today - 3, -3_000, "Credit", to.id)
        payments += Payment(payments.size + 1L, to.id, today - 3, 3_000, "Credit", from.id)
    }
    // Part of a deposit in time, and more of it late.
    invoices += Invoice(53, DocumentKind.INVOICE, DocumentKind.INVOICE.number(53), DocumentStatus.SENT, IncomeType.EVENTS, 1, null, today - 12, today + 30, depositCents = 30_000, depositDueDate = today - 5)
    lines += InvoiceLine(lines.size + 1L, 53, "Ceremony", 1, 90_000)
    for (day in listOf(today - 8, today - 2)) payments += Payment(payments.size + 1L, 53, day, 10_000, "Cash")
    // Part of a deposit that is now the whole amount, because the rest was called off.
    invoices += Invoice(54, DocumentKind.INVOICE, DocumentKind.INVOICE.number(54), DocumentStatus.SENT, IncomeType.EVENTS, 2, null, today - 12, today + 30, depositCents = 30_000, depositDueDate = today - 5)
    lines += InvoiceLine(lines.size + 1L, 54, "Ceremony", 1, 30_000)
    payments += Payment(payments.size + 1L, 54, today - 8, 10_000, "Cash")

    val expenses = List(60) {
        val amount = cents(60_000)
        val category = ExpenseCategory.entries.filter { c -> c != ExpenseCategory.EQUIPMENT }.random(this)
        Expense(it + 1L, day(), some("Harp Strings Direct", "harp strings direct ", "Officeworks", "Musicians' Insurance", ""), category, amount, gst(amount), some(100, 100, 40, 33), if (maybe(2)) null else "receipt$it.jpg", supplierAbn = if (maybe(3)) "51824753556" else "", otherCategory = if (category == ExpenseCategory.OTHER) some("", "Harp transport", "harp transport", "Dry cleaning") else "")
    } + List(5) { Expense(61L + it, today - 365 * it - 368, "Yearly cover", ExpenseCategory.INSURANCE, 42_000) } + List(5) { Expense(66L + it, today - 30 * it - 33, "Phone plan", ExpenseCategory.PHONE, 5_500, businessPercent = 40) }

    // Short, so that the file is too. The sample business has the usual wording.
    val wordings = ContractKind.entries.map { kind -> ContractWording(kind, listOf(Clause("What", Detail.entries.joinToString("\n") { "${it.label}: [${it.label}]" }), Clause("", "Thank you [client]. [nobody knows]")).stored()) }
    HarpyData(
        settings = settings.copy(businessName = "Willow Harp", email = "hello@example.com", packingTemplate = "Harp and cover\nTuning key\n\nStool "), branding = Branding(tagline = "Music for the day "),
        clients = clients, clientContacts = madeUpContacts(), students = students, bookings = bookings, invoices = invoices.map { i -> i.withCalls(bookings.firstOrNull { it.id == i.bookingId }) }, invoiceLines = lines, payments = payments, invoiceBookings = covers, expenses = expenses,
        lessonNotes = List(20) { LessonNote(it + 1L, it % 4 + 1L, null, today - it * 5, "Scales $it", if (maybe(3)) "" else "Bars $it to ${it + 8}") },
        packing = bookings.filter { it.date >= today && maybe(3) }.flatMap { b -> List(3) { b.id to it } }.mapIndexed { i, (b, at) -> PackingItem(i + 1L, b, listOf("Harp and cover", "tuning key", "Lights")[at], maybe(2), at) },
        songs = List(9) { Song(it + 1L, "Piece ${it + 1}", if (it % 2 == 0) "Debussy" else "", "Calm, Classical", it % 4 * 2) },
        setListItems = List(40) { SetListItem(it + 1L, bookings[56 + it % 12].id, if (maybe(4)) null else nextLong(1, 10), "Piece in list $it", some("", "Processional", "Signing"), maybe(3), it / 12) },
        packages = if (seed == 1) emptyList() else listOf(ServicePackage(1, "Ceremony", "Up to 1 hour", 65_000)),
        trips = List(45) { i ->
            val to = bookings.filter { it.date < today && it.type != BookingType.LESSON }.random(this).takeUnless { maybe(4) }
            Trip(i + 1L, to?.date ?: day(), some("Playing", "Rehearsal", ""), some("Home", "Home", "Mum's place", ""), to?.venue ?: "Fremantle", nextLong(1, 900), some("Outback", "outback", "Kombi", ""), to?.id, some(null, true, false))
        },
        kmRates = if (seed == 2) listOf(KmRate(2027, 93), KmRate(2025, 90)) else emptyList(),
        equipment = List(16) {
            val bought = day(past = 1500).takeUnless { maybe(7) }
            val price = some(4_500L, 65_000L, 389_000L, 1_999_999L, 2_000_000L, 3_850_000L)
            val sold = if (bought != null && maybe(4)) minOf(today, bought + nextInt(900)) else null
            val before = if (maybe(5)) FinancialYear.of(today).endYear - some(1, 2) else null
            Equipment(
                it + 1L, if (it < 5) EquipmentKind.HARP else EquipmentKind.entries.random(this), if (maybe(9)) "" else "Thing ${it + 1}", supplier = some("", "Lever and Pedal Harps"), boughtDate = bought, amountCents = if (maybe(9)) 0 else price, gstCents = gst(price), businessPercent = some(100, 100, 80, 35, 0),
                receiptFile = if (maybe(2)) null else "harp$it.jpg", businessFrom = if (bought != null && maybe(4)) bought + nextInt(300) else null, lastValueCents = before?.let { price / 2 }, lastValueYear = before, lifeYears = some(null, 5, 10, 25), soldDate = sold, soldCents = if (sold == null) 0 else price / some(2L, 3L, 1L),
                soldGstCents = if (sold == null) 0 else gst(price / 2), otherKind = if (maybe(3)) "Tuner" else "",
            )
        },
        harpProfiles = listOf(HarpProfile(1), HarpProfile(2, HarpType.LEVER, 4, 41), HarpProfile(3, HarpType.OTHER, otherType = "Wire harp")),
        careJobs = List(9) { CareJob(it + 1L, it % 5 + 1L, some("Regulation", "New bass wires"), CareKind.REGULATION, some(1, 12, 18, 24, 36), today - nextInt(900), if (maybe(4)) today + nextInt(-5, 20) else null) },
        careEntries = List(25) { CareEntry(it + 1L, it % 5 + 1L, if (it < 9 && !maybe(3)) it + 1L else null, day(), CareKind.entries.random(this), "Buzz", if (maybe(2)) "3C,4F" else "") }.map { e -> e.copy(equipmentId = e.jobId?.let { (it - 1) % 5 + 1 } ?: e.equipmentId) },
        otherIncome = List(22) { cents(40_000).let { c -> OtherIncome(it + 1L, day(), OtherIncomeKind.entries.random(this), some("Harbour View Hotel", "APRA", ""), c, gst(c), otherKind = some("", "Arranging music", "arranging music")) } },
        homeHours = List(50) { HomeHours(it + 1L, day(), nextInt(1, 300), HomeWork.entries.random(this), bookingId = if (maybe(6)) nextLong(1, 40) else null) },
        taxYearDetails = listOf(TaxYearDetails(FinancialYear.of(today).endYear, 4_200_000, 150_000, homeRateCents = if (seed == 3) 72 else null), TaxYearDetails(FinancialYear.of(today).endYear - 1, 9_000_000, locked = true, claimHomeHours = seed != 2)),
        timeOff = listOf(TimeOff(1, today + 10, today + 20, "Holiday"), TimeOff(2, today + 60, today + 60)),
        // Two were added in both places, and one has a name that Harpy uses.
        ownBookingTypes = listOf("photo shoot", "Open mic", "garden party", " Photo shoot", "wedding", "open mic").mapIndexed { i, name -> OwnBookingType(i + 1L, name, i / 2) },
        followUps = FollowUpKind.entries.flatMap { kind -> List(4) { nextLong(1, 50) }.distinct().map { FollowUp(kind, it, some(null, today - 2, today + 5)) } },
        untoldChanges = bookings.filter { it.clientId != null && it.date > today - 20 && maybe(6) }.map { UntoldChange(it.id, it.date - some(0, 7), it.startMinute - some(0, 30), it.venue.ifEmpty { some("", "Old hall") }) },
        contractWordings = wordings,
        contracts = bookings.filter { it.clientId != null && it.date > today - 60 && maybe(5) }.mapIndexed { i, b ->
            val signed = maybe(3)
            Contract(i + 1L, if (i % 4 == 3) b.payerId!! else b.clientId!!, b.id.takeUnless { maybe(6) }, if (b.type == BookingType.LESSON) ContractKind.LESSONS else ContractKind.PERFORMANCE, if (signed) some(ContractStatus.SIGNED, ContractStatus.CANCELLED) else ContractStatus.DRAFT, b.date - 30, signerName = if (signed) "Priya N" else "", signature = if (signed) "1,2 3,4|5,6 7,8" else "", signedDate = if (signed) b.date - 20 else null, signedMinute = 615, harpistName = "Willow")
        }.let { drafts -> HarpyData(settings = settings, clients = clients, students = students, bookings = bookings, invoices = invoices, invoiceLines = lines, invoiceBookings = covers, contracts = drafts, contractWordings = wordings).run { drafts.map { it.copy(clauses = draftClauses(it)) } } },
    )
}

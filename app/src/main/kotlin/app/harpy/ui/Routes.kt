package app.harpy.ui

import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import app.harpy.HarpyViewModel
import app.harpy.data.ContractKind
import app.harpy.data.DeletedRecord
import app.harpy.data.EquipmentKind
import app.harpy.data.ExpenseCategory
import app.harpy.data.HarpyData
import app.harpy.data.HarpyDb
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate

/**
 * Every place in the app. Features link to each other through these functions only, so a link can
 * be written before the screen behind it exists. An id of 0 opens a blank form.
 */
object Routes {
    const val HOME = "home"
    const val CALENDAR = "calendar"
    const val MONEY = "money"
    const val MUSIC = "music"
    const val TAX = "tax"

    const val WELCOME = "welcome"
    const val SEARCH = "search"
    const val SETTINGS = "settings"
    const val BACKUP = "backup"
    const val RESTORE = "restore"
    const val CLIENTS = "clients"
    const val PACKAGES = "packages"
    const val EXPENSES = "expenses"
    const val TRIPS = "trips"
    const val PHONE_CALENDAR = "phoneCalendar"
    const val EQUIPMENT = "equipment"
    const val HARPS = "harps"
    const val EMAIL = "email"
    const val EMAIL_SETUP = "emailSetup"
    const val DELETED = "deleted"
    const val APP_LOCK = "appLock"
    const val FOLLOW_UPS = "followUps"
    const val OTHER_INCOME = "otherIncome"
    const val HOME_HOURS = "homeHours"
    const val TIME_OFF = "timeOff"
    const val GIGS = "gigs"
    const val MUSICIANS = "musicians"
    const val GIG_LINKS = "gigLinks"
    const val MAPS = "maps"
    const val SYNC = "sync"
    /** From the button on the website that connects this phone to it. */
    fun joinSync(host: String, code: String) = "$SYNC?join=${Uri.encode("$host/$code")}"

    /** [route] is a list that shows a financial year at a time: [EXPENSES], [TRIPS], [HOME_HOURS] or [OTHER_INCOME]. Alone, it starts with this year. */
    fun inYear(route: String, endYear: Int) = route + query("year" to endYear)
    /** These go by the year a financial year ends in. */
    fun yearChecklist(endYear: Int) = "yearChecklist/$endYear"
    fun bankCheck(endYear: Int) = "bankCheck/$endYear"
    /** [lineId] is any of several lines from one place on a bank statement. */
    fun addBankLines(lineId: Long) = "addBankLines/$lineId"

    fun booking(id: Long) = "booking/$id"

    /** [start] is a minute of [date]. [again] is a booking to copy: the same thing on another day, or more of the same run. */
    fun editBooking(id: Long = 0, date: Long? = null, clientId: Long? = null, studentId: Long? = null, again: Long? = null, start: Int? = null) =
        "editBooking/$id" + query("date" to date, "client" to clientId, "student" to studentId, "again" to again, "start" to start)
    /** To give a booking that was called off another day, so that what was written and paid for it stays with it. */
    fun newDayFor(id: Long) = editBooking(id, again = id)
    fun client(id: Long) = "client/$id"
    fun editClient(id: Long = 0) = "editClient/$id"
    fun student(id: Long) = "student/$id"
    fun editStudent(id: Long = 0, clientId: Long? = null) = "editStudent/$id" + query("client" to clientId)
    fun editLessonNote(id: Long = 0, studentId: Long? = null, bookingId: Long? = null) = "editLessonNote/$id" + query("student" to studentId, "booking" to bookingId)

    const val LESSONS_TO_BILL = "lessonsToBill"
    fun invoice(id: Long) = "invoice/$id"
    /** [toBill] fills in the lessons and other bookings that the client hasn't been invoiced for. */
    fun editInvoice(id: Long = 0, quote: Boolean = false, bookingId: Long? = null, clientId: Long? = null, toBill: Boolean = false) =
        "editInvoice/$id" + query("quote" to if (quote) 1L else 0L, "booking" to bookingId, "client" to clientId, "toBill" to if (toBill) 1L else null)

    /** [emailId] is any email in the conversation. */
    fun conversation(emailId: Long) = "conversation/$emailId"
    fun writeEmail(draftId: Long) = "writeEmail/$draftId"
    fun emailPage(emailId: Long) = "emailPage/$emailId"

    fun invoicePaper(id: Long) = "invoicePaper/$id"
    fun receipt(paymentId: Long) = "receipt/$paymentId"

    const val INVOICE_EMAIL = "invoiceEmail"
    const val BRANDING = "branding"
    const val CONTRACTS = "contracts"
    fun contract(id: Long) = "contract/$id"
    fun editContract(id: Long = 0, bookingId: Long? = null, clientId: Long? = null) = "editContract/$id" + query("booking" to bookingId, "client" to clientId)
    fun signContract(id: Long) = "signContract/$id"
    fun contractPaper(id: Long) = "contractPaper/$id"
    fun wording(kind: ContractKind) = "wording/${kind.ordinal}"

    /** A new song goes straight onto the set list of [bookingId], when there is one. */
    fun editSong(id: Long = 0, bookingId: Long? = null, title: String? = null) = "editSong/$id" + query("booking" to bookingId, "title" to title?.let(Uri::encode))
    fun song(id: Long) = "song/$id"
    fun playSong(id: Long) = "playSong/$id"
    fun setList(bookingId: Long) = "setList/$bookingId"
    /** Starts at [itemId], or at the beginning. */
    fun playSetList(bookingId: Long, itemId: Long? = null) = "playSetList/$bookingId" + query("item" to itemId)
    fun packing(bookingId: Long) = "packing/$bookingId"

    /** [cents] is an amount found on a bank statement. [fix] is a PurchaseGap to go through one purchase after another. [likeId] is an earlier expense to copy. [shared] is the address of a receipt that another app sent to Harpy. */
    fun editExpense(id: Long = 0, category: ExpenseCategory? = null, supplier: String? = null, date: Long? = null, likeId: Long? = null, shared: Uri? = null, cents: Long? = null, fix: String? = null) =
        "editExpense/$id" + query("category" to category?.ordinal?.toLong(), "date" to date, "cents" to cents, "fix" to fix, "supplier" to supplier?.let(Uri::encode), "like" to likeId, "shared" to shared?.let { Uri.encode("$it") })
    /** [cents] is an amount found on a bank statement. */
    fun editOtherIncome(id: Long = 0, date: Long? = null, cents: Long? = null) = "editOtherIncome/$id" + query("date" to date, "cents" to cents)
    fun editTrip(id: Long = 0, bookingId: Long? = null) = "editTrip/$id" + query("booking" to bookingId)

    fun editEquipment(id: Long = 0, kind: EquipmentKind? = null, fix: String? = null) = "editEquipment/$id" + query("kind" to kind?.ordinal?.toLong(), "fix" to fix)

    /** A gig the harpist hosts. Its date, venue and set list are its booking's. */
    fun gig(id: Long) = "gig/$id"
    /** [bookingId] is something already in the calendar to plan as a gig. */
    fun editGig(id: Long = 0, bookingId: Long? = null) = "editGig/$id" + query("booking" to bookingId)
    fun gigMusicians(gigId: Long) = "gigMusicians/$gigId"
    fun gigSound(gigId: Long) = "gigSound/$gigId"
    fun gigCounts(gigId: Long) = "gigCounts/$gigId"
    fun musician(id: Long) = "musician/$id"
    /** Someone new goes straight onto the gig [gigId], when there is one. */
    fun editMusician(id: Long = 0, gigId: Long? = null) = "editMusician/$id" + query("gig" to gigId)
    /** All the demos, or the ones for one gig. */
    fun demos(gigId: Long? = null) = "demos" + query("gig" to gigId)

    fun harp(id: Long) = "harp/$id"
    fun harpSetup(harpId: Long) = "harpSetup/$harpId"

    /** [string] is a HarpString place, for logging a string that has just been picked. */
    fun editCare(id: Long = 0, harpId: Long, jobId: Long? = null, string: Int? = null) =
        "editCare/$id" + query("harp" to harpId, "job" to jobId, "string" to string?.toLong())
    fun editCareJob(id: Long = 0, harpId: Long) = "editCareJob/$id" + query("harp" to harpId)

    val TABS = setOf(HOME, CALENDAR, MONEY, MUSIC, TAX)

    private fun query(vararg values: Pair<String, Any?>): String =
        values.filter { it.second != null }.joinToString("&") { "${it.first}=${it.second}" }.let { if (it.isEmpty()) "" else "?$it" }
}

/** Every move goes through here. A tab replaces the current tab; anything else opens on top. */
fun NavHostController.open(route: String) = navigate(route) {
    launchSingleTop = true
    if (route in Routes.TABS) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        restoreState = true
    }
}

/** What every screen receives: the records, a way to change them, and a way to move around. */
@Stable
class HarpyScope(val data: HarpyData, private val viewModel: HarpyViewModel, private val nav: NavHostController) {
    /** Epoch day in the phone's time zone. */
    val today: Long get() = LocalDate.now().toEpochDay()

    /**
     * Changes the records, then calls [then] with the result. If that would alter a locked financial
     * year, nothing changes, Harpy says why, and [refused] is called instead: use it to let a form be saved again.
     * Changes are made one after another, so keep [block] quick.
     */
    fun <T> write(then: (T) -> Unit = {}, refused: () -> Unit = {}, block: suspend HarpyDb.() -> T) = viewModel.write(then, refused, block)

    /** For something slow that keeps files and touches no money, such as copying in sheet music. Unlike [write], it holds up no other change. */
    fun <T> keepFile(then: (T) -> Unit = {}, block: suspend HarpyDb.() -> T) = viewModel.keepFile(then, block)

    /**
     * Deletes a record so that it can be put back for a week. [title] names it, such as "Expense, Strings Direct".
     * Pass its [files], as paths inside filesDir, and don't delete them: Harpy does once the week is over.
     */
    fun delete(title: String, files: List<String> = emptyList(), then: () -> Unit = {}, block: suspend HarpyDb.() -> Unit) = viewModel.delete(title, files, then, block)

    /** Saves a record that has let go of [file], which is kept for a week like anything deleted. A null [file] makes it a plain write. */
    fun dropFile(title: String, file: String?, then: () -> Unit = {}, refused: () -> Unit = {}, block: suspend HarpyDb.() -> Unit) = viewModel.dropFile(title, file, then, refused, block)

    fun putBack(record: DeletedRecord) = viewModel.putBack(record)
    fun forget(records: List<DeletedRecord>) = viewModel.forget(records)

    /** What each client was last sent, for noticing that an invoice has changed since. */
    val sentCopies: StateFlow<Map<Long, Int>> get() = viewModel.sentCopies
    fun sentAgain(invoiceId: Long) = viewModel.sentAgain(invoiceId)

    fun go(route: String) = nav.open(route)

    /** Opens [route] in place of the current screen, such as the new booking after its form is saved. */
    fun replaceWith(route: String) {
        nav.popBackStack()
        go(route)
    }

    fun back() {
        if (nav.previousBackStackEntry != null) nav.popBackStack()
    }

    /** Goes back to [route] if it's underneath, or opens it. Opening a tab from inside it only brings back what was open there. */
    fun backTo(route: String) {
        if (!nav.popBackStack(route, inclusive = false)) go(route)
    }

    /**
     * Closes everything on top of Home. go(Routes.HOME) is for the tab bar: from any other screen it
     * brings that screen straight back, because each tab remembers what was open on it.
     */
    fun closeAll() {
        nav.popBackStack(nav.graph.findStartDestination().id, inclusive = false)
    }

    /** Leaves the current screen and the one under it, for deleting from an edit form. */
    fun backTwice() {
        back()
        back()
    }
}

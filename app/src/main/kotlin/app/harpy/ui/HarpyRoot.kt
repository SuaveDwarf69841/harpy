package app.harpy.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.harpy.HarpyViewModel
import app.harpy.data.ContractKind
import app.harpy.data.EquipmentKind
import app.harpy.data.ExpenseCategory
import app.harpy.data.HarpyData
import app.harpy.domain.FinancialYear
import app.harpy.feature.backup.BackupScreen
import app.harpy.feature.backup.RestoreScreen
import app.harpy.feature.bank.AddBankLinesScreen
import app.harpy.feature.bank.BankCheckScreen
import app.harpy.feature.bookings.BookingScreen
import app.harpy.feature.bookings.CalendarScreen
import app.harpy.feature.bookings.EditBookingScreen
import app.harpy.feature.bookings.TimeOffScreen
import app.harpy.feature.clients.ClientScreen
import app.harpy.feature.clients.ClientsScreen
import app.harpy.feature.clients.EditClientScreen
import app.harpy.feature.contracts.ContractPaperScreen
import app.harpy.feature.contracts.ContractScreen
import app.harpy.feature.contracts.ContractsScreen
import app.harpy.feature.contracts.EditContractScreen
import app.harpy.feature.contracts.SignContractScreen
import app.harpy.feature.contracts.WordingScreen
import app.harpy.feature.email.ConversationScreen
import app.harpy.feature.email.EmailPageScreen
import app.harpy.feature.email.EmailScreen
import app.harpy.feature.email.EmailSetupScreen
import app.harpy.feature.email.WriteEmailScreen
import app.harpy.feature.expenses.EditEquipmentScreen
import app.harpy.feature.expenses.EditExpenseScreen
import app.harpy.feature.expenses.EditTripScreen
import app.harpy.feature.expenses.EquipmentScreen
import app.harpy.feature.expenses.ExpensesScreen
import app.harpy.feature.expenses.PurchaseGap
import app.harpy.feature.expenses.TripsScreen
import app.harpy.feature.followups.FollowUpsScreen
import app.harpy.feature.gigs.DemosScreen
import app.harpy.feature.gigs.EditGigScreen
import app.harpy.feature.gigs.EditMusicianScreen
import app.harpy.feature.gigs.GigCountsScreen
import app.harpy.feature.gigs.GigLinksScreen
import app.harpy.feature.gigs.GigMusiciansScreen
import app.harpy.feature.gigs.GigScreen
import app.harpy.feature.gigs.GigsScreen
import app.harpy.feature.gigs.MusicianScreen
import app.harpy.feature.gigs.MusiciansScreen
import app.harpy.feature.gigs.SoundScreen
import app.harpy.feature.harps.EditCareJobScreen
import app.harpy.feature.harps.EditCareScreen
import app.harpy.feature.harps.HarpScreen
import app.harpy.feature.harps.HarpSetupScreen
import app.harpy.feature.harps.HarpsScreen
import app.harpy.feature.home.HomeScreen
import app.harpy.feature.homehours.HomeHoursScreen
import app.harpy.feature.income.EditOtherIncomeScreen
import app.harpy.feature.income.OtherIncomeScreen
import app.harpy.feature.invoices.EditInvoiceScreen
import app.harpy.feature.invoices.InvoiceEmailScreen
import app.harpy.feature.invoices.InvoicePaperScreen
import app.harpy.feature.invoices.ReceiptScreen
import app.harpy.feature.invoices.InvoiceScreen
import app.harpy.feature.invoices.LessonsToBillScreen
import app.harpy.feature.invoices.MoneyScreen
import app.harpy.feature.invoices.PackagesScreen
import app.harpy.feature.lock.AppLockScreen
import app.harpy.feature.maps.MapsScreen
import app.harpy.feature.music.EditSongScreen
import app.harpy.feature.music.MusicScreen
import app.harpy.feature.music.PlaySetListScreen
import app.harpy.feature.music.PlaySongScreen
import app.harpy.feature.music.SetListScreen
import app.harpy.feature.music.SongScreen
import app.harpy.feature.paper.BrandingScreen
import app.harpy.feature.phonecalendar.PhoneCalendarScreen
import app.harpy.feature.reminders.PackingScreen
import app.harpy.feature.search.SearchScreen
import app.harpy.feature.settings.SettingsScreen
import app.harpy.feature.sync.SyncScreen
import app.harpy.feature.students.EditLessonNoteScreen
import app.harpy.feature.students.EditStudentScreen
import app.harpy.feature.students.StudentScreen
import app.harpy.feature.tax.TaxScreen
import app.harpy.feature.tax.YearChecklistScreen
import app.harpy.feature.undo.DeletedScreen
import app.harpy.feature.welcome.WelcomeScreen
import kotlinx.coroutines.flow.first

/** Marks whatever stays fixed at the bottom of a screen, for the preview tour. */
const val BOTTOM_BAR = "bottomBar"

private val TABS = listOf(
    Tab(Routes.HOME, "Home", Icons.Outlined.Home, Icons.Filled.Home),
    Tab(Routes.CALENDAR, "Calendar", Icons.Outlined.CalendarMonth, Icons.Filled.CalendarMonth),
    Tab(Routes.MONEY, "Money", Icons.Outlined.Payments, Icons.Filled.Payments),
    Tab(Routes.MUSIC, "Music", Icons.Outlined.MusicNote, Icons.Filled.MusicNote),
    Tab(Routes.TAX, "Tax", Icons.Outlined.AccountBalance, Icons.Filled.AccountBalance),
)

@Composable
fun HarpyRoot(
    data: HarpyData,
    viewModel: HarpyViewModel,
    openRoute: String? = null,
    onRouteOpened: (String) -> Unit = {},
    nav: NavHostController = rememberNavController(),
) {
    val current by nav.currentBackStackEntryAsState()
    val currentRoute = current?.destination?.route
    // NavHost builds its graph once, so screens must read the newest data through this state.
    val latest by rememberUpdatedState(HarpyScope(data, viewModel, nav))

    LaunchedEffect(openRoute) {
        if (openRoute != null) {
            // There is nowhere to go until NavHost has been laid out, which can come later than this.
            nav.currentBackStackEntryFlow.first()
            // Each shared receipt gets a form of its own, even while another one is still open.
            if ("shared=" in openRoute) nav.navigate(openRoute) else nav.open(openRoute)
            onRouteOpened(openRoute)
        }
    }

    TabFrame(TABS, currentRoute, nav::open, notices = { Notices(viewModel) }) { padding ->
        NavHost(
            nav, Routes.HOME, Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
            enterTransition = { arrive(initialState, targetState, forward = true) }, exitTransition = { fadeOut(tween(90)) },
            popEnterTransition = { arrive(initialState, targetState, forward = false) }, popExitTransition = { fadeOut(tween(90)) },
        ) {
            screen(Routes.HOME) { latest.HomeScreen() }
            screen(Routes.WELCOME) { latest.WelcomeScreen() }
            screen(Routes.SETTINGS) { latest.SettingsScreen() }
            screen(Routes.BACKUP) { latest.BackupScreen() }
            screen(Routes.RESTORE) { latest.RestoreScreen() }
            screen("${Routes.SYNC}?join={join}") { latest.SyncScreen(it.text("join")) }
            screen(Routes.APP_LOCK) { latest.AppLockScreen() }
            screen(Routes.FOLLOW_UPS) { latest.FollowUpsScreen() }
            screen(Routes.DELETED) { latest.DeletedScreen() }
            screen(Routes.PHONE_CALENDAR) { latest.PhoneCalendarScreen() }

            screen(Routes.EMAIL) { latest.EmailScreen() }
            screen(Routes.EMAIL_SETUP) { latest.EmailSetupScreen() }
            screen("conversation/{id}") { latest.ConversationScreen(it.id) }
            screen("writeEmail/{id}") { latest.WriteEmailScreen(it.id) }
            screen("emailPage/{id}") { latest.EmailPageScreen(it.id) }

            screen(Routes.CALENDAR) { latest.CalendarScreen() }
            screen(Routes.TIME_OFF) { latest.TimeOffScreen() }
            screen("booking/{id}") { latest.BookingScreen(it.id) }
            screen("editBooking/{id}?date={date}&client={client}&student={student}&again={again}&start={start}") {
                latest.EditBookingScreen(it.id, it["date"], it["client"], it["student"], it["again"], it["start"]?.toInt())
            }
            screen(Routes.SEARCH) { latest.SearchScreen() }
            screen(Routes.CLIENTS) { latest.ClientsScreen() }
            screen("client/{id}") { latest.ClientScreen(it.id) }
            screen("editClient/{id}") { latest.EditClientScreen(it.id) }
            screen("student/{id}") { latest.StudentScreen(it.id) }
            screen("editStudent/{id}?client={client}") { latest.EditStudentScreen(it.id, it["client"]) }
            screen("editLessonNote/{id}?student={student}&booking={booking}") { latest.EditLessonNoteScreen(it.id, it["student"], it["booking"]) }

            screen(Routes.MONEY) { latest.MoneyScreen() }
            screen(Routes.PACKAGES) { latest.PackagesScreen() }
            screen(Routes.LESSONS_TO_BILL) { latest.LessonsToBillScreen() }
            screen("invoice/{id}") { latest.InvoiceScreen(it.id) }
            screen("editInvoice/{id}?quote={quote}&booking={booking}&client={client}&toBill={toBill}") {
                latest.EditInvoiceScreen(it.id, it["quote"] == 1L, it["booking"], it["client"], it["toBill"] == 1L)
            }

            screen("invoicePaper/{id}") { latest.InvoicePaperScreen(it.id) }
            screen("receipt/{id}") { latest.ReceiptScreen(it.id) }
            screen(Routes.INVOICE_EMAIL) { latest.InvoiceEmailScreen() }
            screen(Routes.BRANDING) { latest.BrandingScreen() }
            screen(Routes.CONTRACTS) { latest.ContractsScreen() }
            screen("contract/{id}") { latest.ContractScreen(it.id) }
            screen("editContract/{id}?booking={booking}&client={client}") { latest.EditContractScreen(it.id, it["booking"], it["client"]) }
            screen("signContract/{id}") { latest.SignContractScreen(it.id) }
            screen("contractPaper/{id}") { latest.ContractPaperScreen(it.id) }
            screen("wording/{id}") { args -> latest.WordingScreen(ContractKind.entries[args.id.toInt()]) }

            screen(Routes.MUSIC) { latest.MusicScreen() }
            screen("editSong/{id}?booking={booking}&title={title}") { latest.EditSongScreen(it.id, it["booking"], it.text("title")) }
            screen("song/{id}") { latest.SongScreen(it.id) }
            screen("playSong/{id}") { latest.PlaySongScreen(it.id) }
            screen("playSetList/{id}?item={item}") { latest.PlaySetListScreen(it.id, it["item"]) }
            screen("setList/{id}") { latest.SetListScreen(it.id) }

            screen("packing/{id}") { latest.PackingScreen(it.id) }

            screen(Routes.MAPS) { latest.MapsScreen() }

            screen(Routes.GIG_LINKS) { latest.GigLinksScreen() }
            screen(Routes.GIGS) { latest.GigsScreen() }
            screen("gig/{id}") { latest.GigScreen(it.id) }
            screen("editGig/{id}?booking={booking}") { latest.EditGigScreen(it.id, it["booking"]) }
            screen("gigMusicians/{id}") { latest.GigMusiciansScreen(it.id) }
            screen("gigSound/{id}") { latest.SoundScreen(it.id) }
            screen("gigCounts/{id}") { latest.GigCountsScreen(it.id) }
            screen("demos?gig={gig}") { latest.DemosScreen(it["gig"]) }
            screen(Routes.MUSICIANS) { latest.MusiciansScreen() }
            screen("musician/{id}") { latest.MusicianScreen(it.id) }
            screen("editMusician/{id}?gig={gig}") { latest.EditMusicianScreen(it.id, it["gig"]) }

            screen(Routes.HARPS) { latest.HarpsScreen() }
            screen("harp/{id}") { latest.HarpScreen(it.id) }
            screen("harpSetup/{id}") { latest.HarpSetupScreen(it.id) }
            screen("editCare/{id}?harp={harp}&job={job}&string={string}") { latest.EditCareScreen(it.id, it["harp"], it["job"], it["string"]) }
            screen("editCareJob/{id}?harp={harp}") { latest.EditCareJobScreen(it.id, it["harp"]) }

            screen("${Routes.EXPENSES}?year={year}") { latest.ExpensesScreen(it.year) }
            screen("editExpense/{id}?category={category}&date={date}&supplier={supplier}&like={like}&shared={shared}&cents={cents}&fix={fix}") {
                latest.EditExpenseScreen(it.id, it["category"]?.let { i -> ExpenseCategory.entries[i.toInt()] }, it.text("supplier"), it["date"], it["like"], it.text("shared"), it["cents"], it.text("fix")?.let(PurchaseGap::valueOf))
            }
            screen("${Routes.TRIPS}?year={year}") { latest.TripsScreen(it.year) }
            screen("editTrip/{id}?booking={booking}") { latest.EditTripScreen(it.id, it["booking"]) }
            screen(Routes.EQUIPMENT) { latest.EquipmentScreen() }
            screen("editEquipment/{id}?kind={kind}&fix={fix}") {
                latest.EditEquipmentScreen(it.id, it["kind"]?.let { i -> EquipmentKind.entries[i.toInt()] }, it.text("fix")?.let(PurchaseGap::valueOf))
            }

            screen("${Routes.OTHER_INCOME}?year={year}") { latest.OtherIncomeScreen(it.year) }
            screen("editOtherIncome/{id}?date={date}&cents={cents}") { latest.EditOtherIncomeScreen(it.id, it["date"], it["cents"]) }

            screen(Routes.TAX) { latest.TaxScreen() }
            screen("${Routes.HOME_HOURS}?year={year}") { latest.HomeHoursScreen(it.year) }
            screen("bankCheck/{id}") { latest.BankCheckScreen(it.id.toInt()) }
            screen("addBankLines/{id}") { latest.AddBankLinesScreen(it.id) }
            screen("yearChecklist/{id}") { latest.YearChecklistScreen(FinancialYear(it.id.toInt())) }
        }
    }
}

/** Changing tab fades; going into something slides in a little from the side, and back again. */
private fun arrive(from: NavBackStackEntry, to: NavBackStackEntry, forward: Boolean): EnterTransition {
    val fade = fadeIn(tween(200, delayMillis = 60))
    if (from.destination.route in Routes.TABS && to.destination.route in Routes.TABS) return fade
    return fade + slideInHorizontally(tween(260, easing = LinearOutSlowInEasing)) { if (forward) it / 12 else -it / 12 }
}

/** What a route carries. Nearly always numbers; anything missing is null. */
private class Args(private val values: Map<String, String?>) {
    val id: Long get() = get("id")!!
    val year: FinancialYear? get() = get("year")?.let { FinancialYear(it.toInt()) }
    operator fun get(name: String): Long? = values[name]?.toLongOrNull()
    fun text(name: String): String? = values[name]
}

private fun NavGraphBuilder.screen(route: String, content: @Composable (Args) -> Unit) {
    val names = Regex("\\{(\\w+)\\}").findAll(route).map { it.groupValues[1] }.toList()
    composable(
        route,
        arguments = names.map { name ->
            navArgument(name) {
                type = NavType.StringType
                if (name != "id") nullable = true
            }
        },
    ) { entry -> content(Args(names.associateWith { entry.arguments?.getString(it) })) }
}

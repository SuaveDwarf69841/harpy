package app.harpy.ui

import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.foundation.layout.WindowInsets
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.harpy.HarpyViewModel
import app.harpy.data.EquipmentKind
import app.harpy.data.ExpenseCategory
import app.harpy.data.HarpyData
import app.harpy.feature.bookings.BookingScreen
import app.harpy.feature.bookings.CalendarScreen
import app.harpy.feature.bookings.EditBookingScreen
import app.harpy.feature.clients.ClientScreen
import app.harpy.feature.clients.ClientsScreen
import app.harpy.feature.clients.EditClientScreen
import app.harpy.feature.expenses.EditEquipmentScreen
import app.harpy.feature.expenses.EditExpenseScreen
import app.harpy.feature.expenses.EditTripScreen
import app.harpy.feature.expenses.EquipmentScreen
import app.harpy.feature.expenses.ExpensesScreen
import app.harpy.feature.expenses.TripsScreen
import app.harpy.feature.home.HomeScreen
import app.harpy.feature.invoices.EditInvoiceScreen
import app.harpy.feature.invoices.InvoiceScreen
import app.harpy.feature.invoices.MoneyScreen
import app.harpy.feature.invoices.PackagesScreen
import app.harpy.feature.music.EditSongScreen
import app.harpy.feature.music.MusicScreen
import app.harpy.feature.music.PlaySetListScreen
import app.harpy.feature.music.PlaySongScreen
import app.harpy.feature.music.SetListScreen
import app.harpy.feature.music.SongScreen
import app.harpy.feature.reminders.PackingScreen
import app.harpy.feature.settings.SettingsScreen
import app.harpy.feature.tax.TaxScreen

/** Marks whatever stays fixed at the bottom of a screen, for the preview tour. */
const val BOTTOM_BAR = "bottomBar"

private class Tab(val route: String, val label: String, val icon: ImageVector)

private val TABS = listOf(
    Tab(Routes.HOME, "Home", Icons.Outlined.Home),
    Tab(Routes.CALENDAR, "Calendar", Icons.Outlined.CalendarMonth),
    Tab(Routes.MONEY, "Money", Icons.Outlined.Payments),
    Tab(Routes.MUSIC, "Music", Icons.Outlined.MusicNote),
    Tab(Routes.TAX, "Tax", Icons.Outlined.AccountBalance),
)

@Composable
fun HarpyRoot(
    data: HarpyData,
    viewModel: HarpyViewModel,
    openRoute: String? = null,
    onRouteOpened: () -> Unit = {},
    nav: NavHostController = rememberNavController(),
) {
    val current by nav.currentBackStackEntryAsState()
    val currentRoute = current?.destination?.route
    // NavHost builds its graph once, so screens must read the newest data through this state.
    val latest by rememberUpdatedState(HarpyScope(data, viewModel, nav))

    LaunchedEffect(openRoute) {
        if (openRoute != null) {
            nav.open(openRoute)
            onRouteOpened()
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            if (currentRoute in Routes.TABS) {
                NavigationBar(Modifier.testTag(BOTTOM_BAR)) {
                    TABS.forEach { tab ->
                        NavigationBarItem(
                            selected = tab.route == currentRoute,
                            onClick = { nav.open(tab.route) },
                            icon = { Icon(tab.icon, null) },
                            label = { TabLabel(tab.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(nav, Routes.HOME, Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            screen(Routes.HOME) { latest.HomeScreen() }
            screen(Routes.SETTINGS) { latest.SettingsScreen() }

            screen(Routes.CALENDAR) { latest.CalendarScreen() }
            screen("booking/{id}") { latest.BookingScreen(it.id) }
            screen("editBooking/{id}?date={date}&client={client}") { latest.EditBookingScreen(it.id, it["date"], it["client"]) }
            screen(Routes.CLIENTS) { latest.ClientsScreen() }
            screen("client/{id}") { latest.ClientScreen(it.id) }
            screen("editClient/{id}") { latest.EditClientScreen(it.id) }

            screen(Routes.MONEY) { latest.MoneyScreen() }
            screen(Routes.PACKAGES) { latest.PackagesScreen() }
            screen("invoice/{id}") { latest.InvoiceScreen(it.id) }
            screen("editInvoice/{id}?quote={quote}&booking={booking}&client={client}") {
                latest.EditInvoiceScreen(it.id, it["quote"] == 1L, it["booking"], it["client"])
            }

            screen(Routes.MUSIC) { latest.MusicScreen() }
            screen("editSong/{id}") { latest.EditSongScreen(it.id) }
            screen("song/{id}") { latest.SongScreen(it.id) }
            screen("playSong/{id}") { latest.PlaySongScreen(it.id) }
            screen("playSetList/{id}?item={item}") { latest.PlaySetListScreen(it.id, it["item"]) }
            screen("setList/{id}") { latest.SetListScreen(it.id) }

            screen("packing/{id}") { latest.PackingScreen(it.id) }

            screen(Routes.EXPENSES) { latest.ExpensesScreen() }
            screen("editExpense/{id}?category={category}&date={date}&supplier={supplier}") {
                latest.EditExpenseScreen(it.id, it["category"]?.let { i -> ExpenseCategory.entries[i.toInt()] }, it.text("supplier"), it["date"])
            }
            screen(Routes.TRIPS) { latest.TripsScreen() }
            screen("editTrip/{id}?booking={booking}") { latest.EditTripScreen(it.id, it["booking"]) }
            screen(Routes.EQUIPMENT) { latest.EquipmentScreen() }
            screen("editEquipment/{id}?kind={kind}") { latest.EditEquipmentScreen(it.id, it["kind"]?.let { i -> EquipmentKind.entries[i.toInt()] }) }

            screen(Routes.TAX) { latest.TaxScreen() }
        }
    }
}

/** Grows with the phone's text size only as far as five labels still fit side by side. */
@Composable
private fun TabLabel(text: String) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, minOf(density.fontScale, 1.15f))) {
        Text(text, maxLines = 1, softWrap = false)
    }
}

/** What a route carries. Nearly always numbers; anything missing is null. */
private class Args(private val values: Map<String, String?>) {
    val id: Long get() = get("id")!!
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

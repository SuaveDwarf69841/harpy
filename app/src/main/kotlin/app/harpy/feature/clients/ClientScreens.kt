package app.harpy.feature.clients

import androidx.compose.runtime.Composable
import app.harpy.ui.ComingSoon
import app.harpy.ui.HarpyScope

@Composable
fun HarpyScope.ClientsScreen() = ComingSoon("Clients", ::back)

/** Contact details, with the client's bookings and invoices. */
@Composable
fun HarpyScope.ClientScreen(id: Long) = ComingSoon("Client", ::back)

@Composable
fun HarpyScope.EditClientScreen(id: Long) = ComingSoon("Edit client", ::back)

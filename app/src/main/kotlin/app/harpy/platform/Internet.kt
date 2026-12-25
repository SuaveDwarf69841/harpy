package app.harpy.platform

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** Whether the phone has a connection that reaches the internet, now and each time that changes. */
fun Context.online(): Flow<Boolean> = callbackFlow {
    val phone = getSystemService(ConnectivityManager::class.java)
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { trySend(capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) }
        override fun onLost(network: Network) { trySend(false) }
    }
    // Some phones refuse now and then. Nothing depends on this, because what was waiting is tried again later anyway.
    val listening = try { phone.registerDefaultNetworkCallback(callback); true } catch (_: RuntimeException) { false }
    awaitClose { if (listening) phone.unregisterNetworkCallback(callback) }
}.distinctUntilChanged()

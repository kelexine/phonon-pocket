// Author: kelexine <https://github.com/kelexine>
// Purpose: Reports whether a validated internet connection is available.

package dev.kelexine.update

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first

/** Emits the state of the default network each time it changes, until the collector stops. */
fun internetAvailability(context: Context): Flow<Boolean> = callbackFlow {
  val manager = context.getSystemService(ConnectivityManager::class.java)
  val callback = object : ConnectivityManager.NetworkCallback() {
    override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
      // VALIDATED excludes captive portals and Wi-Fi with no route to the internet.
      trySend(capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
    }

    override fun onLost(network: Network) {
      trySend(false)
    }
  }
  manager.registerDefaultNetworkCallback(callback)
  awaitClose { manager.unregisterNetworkCallback(callback) }
}.conflate()

/** Suspends until [online] first reports true, then runs [action] exactly once. */
suspend fun runOnceWhenOnline(online: Flow<Boolean>, action: () -> Unit) {
  online.first { it }
  action()
}

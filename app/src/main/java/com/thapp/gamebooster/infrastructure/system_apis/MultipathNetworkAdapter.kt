package com.thapp.gamebooster.infrastructure.system_apis

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

@Singleton
class MultipathNetworkAdapter @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    fun snapshot(): NetworkRouteSnapshot {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val network = runCatching { manager?.activeNetwork }.getOrNull()
        val capabilities = runCatching { network?.let { manager?.getNetworkCapabilities(it) } }.getOrNull()
        val preference = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && network != null) {
            runCatching { manager?.getMultipathPreference(network) }.getOrNull()
        } else null
        return NetworkRouteSnapshot(
            connected = capabilities != null,
            wifi = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true,
            cellular = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true,
            validated = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            vpnActive = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true,
            multipathPreference = preference,
            capturedAtMillis = System.currentTimeMillis(),
        )
    }

    fun observe(): Flow<NetworkRouteSnapshot> = callbackFlow {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        if (manager == null) {
            trySend(snapshot())
            close()
        } else {
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    trySend(snapshot())
                }

                override fun onLost(network: Network) {
                    trySend(snapshot())
                }

                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    trySend(snapshot())
                }
            }
            trySend(snapshot())
            val registered = runCatching { manager.registerDefaultNetworkCallback(callback) }.isSuccess
            if (registered) {
                awaitClose { runCatching { manager.unregisterNetworkCallback(callback) } }
            } else {
                close()
            }
        }
    }.conflate()
}

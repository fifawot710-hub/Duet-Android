package app.duet.mobile.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class NetworkStatus(
    val isOnline: Boolean = true,
    val isWifi: Boolean = false
)

/**
 * Process-wide reactive network monitor used by offline mode (when auto-offline is enabled)
 * and the download manager (Wi-Fi-only guard).
 */
internal object NetworkMonitor {
    private val _status = MutableStateFlow(NetworkStatus())
    val status: StateFlow<NetworkStatus> = _status.asStateFlow()

    @Volatile private var started = false

    @Synchronized
    fun init(context: Context) {
        if (started) return
        val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return
        started = true
        _status.value = readCurrent(cm)
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    _status.value = readCurrent(cm)
                }

                override fun onLost(network: Network) {
                    _status.value = readCurrent(cm)
                }

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    _status.value = fromCapabilities(caps)
                }
            })
        }
    }

    private fun readCurrent(cm: ConnectivityManager): NetworkStatus {
        val active = cm.activeNetwork ?: return NetworkStatus(isOnline = false, isWifi = false)
        val caps = cm.getNetworkCapabilities(active) ?: return NetworkStatus(isOnline = false, isWifi = false)
        return fromCapabilities(caps)
    }

    private fun fromCapabilities(caps: NetworkCapabilities): NetworkStatus {
        val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val unmetered = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        return NetworkStatus(
            isOnline = hasInternet,
            isWifi = hasInternet && unmetered
        )
    }
}

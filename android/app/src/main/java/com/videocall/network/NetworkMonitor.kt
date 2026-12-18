package com.videocall.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.videocall.signaling.NetworkUtils
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Monitors local network availability using Android ConnectivityManager.
 */
class NetworkMonitor(
    context: Context,
    private val onNetworkChanged: (connected: Boolean, transport: String) -> Unit,
) {
    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val isRegistered = AtomicBoolean(false)
    @Volatile private var lastConnected: Boolean? = null
    @Volatile private var lastTransport: String? = null

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            emitCurrentState()
        }

        override fun onLost(network: Network) {
            emitCurrentState()
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            emitCurrentState()
        }
    }

    fun start() {
        if (isRegistered.compareAndSet(false, true)) {
            try {
                connectivityManager.registerDefaultNetworkCallback(callback)
            } catch (_: Exception) {
                isRegistered.set(false)
            }
        }
    }

    fun stop() {
        if (isRegistered.compareAndSet(true, false)) {
            try {
                connectivityManager.unregisterNetworkCallback(callback)
            } catch (_: Exception) {
            }
        }
    }

    fun isCurrentlyConnected(): Boolean {
        val active = connectivityManager.activeNetwork
        val caps = if (active != null) connectivityManager.getNetworkCapabilities(active) else null
        if (caps != null) return true
        return NetworkUtils.getLocalIpAddresses().isNotEmpty()
    }

    private fun emitCurrentState() {
        val active = connectivityManager.activeNetwork
        val caps = if (active != null) connectivityManager.getNetworkCapabilities(active) else null
        val hasLocalInterface = NetworkUtils.getLocalIpAddresses().isNotEmpty()
        val transport = when {
            caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            hasLocalInterface && caps == null -> "hotspot"
            caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps != null -> "other"
            else -> "none"
        }
        val connected = caps != null || hasLocalInterface
        if (lastConnected == connected && lastTransport == transport) {
            return
        }
        lastConnected = connected
        lastTransport = transport
        onNetworkChanged(connected, transport)
    }
}

package com.example.cloudserver.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Reports the local IPv4 reachability of the device so listeners that failed while
 * the network was down can be repaired immediately instead of waiting for the
 * periodic health worker.
 */
internal class NetworkMonitor(
    context: Context,
    private val scope: CoroutineScope,
    private val onRecovered: suspend (String) -> Unit,
    private val onLost: suspend () -> Unit
) {
    private val connectivityManager =
        context.applicationContext.getSystemService(ConnectivityManager::class.java)
    private var lastAddress: String? = null
    private var pending: Job? = null

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = evaluate()
        override fun onLost(network: Network) = evaluate()
        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = evaluate()
    }

    fun start() {
        val manager = connectivityManager ?: return
        lastAddress = localIpv4()
        // Any reachable transport counts: a LAN without internet still has to serve clients.
        manager.registerNetworkCallback(
            NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                .build(),
            callback
        )
    }

    fun stop() {
        pending?.cancel()
        connectivityManager?.unregisterNetworkCallback(callback)
    }

    private fun evaluate() {
        pending?.cancel()
        // A handoff delivers several callbacks in a burst; react once the state settles.
        pending = scope.launch {
            delay(SETTLE_DELAY_MS)
            val address = localIpv4()
            if (address == lastAddress) return@launch
            lastAddress = address
            if (address == null) onLost() else onRecovered(address)
        }
    }

    private fun localIpv4(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().asSequence()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.asSequence() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { it.isSiteLocalAddress }
            ?.hostAddress
    }.getOrNull()

    private companion object {
        const val SETTLE_DELAY_MS = 1_500L
    }
}

package com.euronav.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import java.net.Inet4Address

/**
 * Figyeli, melyik Wi-Fin van a telefon, és az alkalmazás forgalmát ahhoz köti: a PC csak a helyi hálón
 * érhető el, mobilneten hiába keresnénk (az Android internet nélküli Wi-Finél átváltana arra).
 */
class WifiMonitor(context: Context, private val onChange: (WifiLink?) -> Unit) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val links = LinkedHashMap<Network, WifiLink>()
    private var current: Pair<Network, WifiLink>? = null
    private var started = false

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
            val address = properties.linkAddresses.firstOrNull { it.address is Inet4Address } ?: return
            val ip = address.address.hostAddress ?: return
            val gateways = properties.routes.filter { it.isDefaultRoute }.mapNotNull { it.gateway }
            val details = (gateways + properties.dnsServers)
                .filterIsInstance<Inet4Address>()
                .mapNotNull { it.hostAddress }
                .distinct().sorted()
            links.remove(network)
            links[network] = WifiLink(
                address = ip,
                prefix = address.prefixLength,
                fingerprint = (details + properties.domains.orEmpty()).joinToString(","),
            )
            update()
        }

        override fun onLost(network: Network) {
            links.remove(network)
            update()
        }
    }

    fun start() {
        if (started) return
        started = true
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        manager.registerNetworkCallback(request, callback, Handler(Looper.getMainLooper()))
    }

    fun stop() {
        if (!started) return
        started = false
        manager.unregisterNetworkCallback(callback)
        manager.bindProcessToNetwork(null)
        links.clear()
        current = null
    }

    private fun update() {
        val latest = links.entries.lastOrNull()?.let { it.key to it.value }
        if (latest == current) return
        current = latest
        manager.bindProcessToNetwork(latest?.first)
        onChange(latest?.second)
    }
}

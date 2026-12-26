package com.example.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.Inet4Address

/** Use LinkProperties and transport capabilities, not private-IP heuristics. */
object ConnectedLanNetworks {
    fun snapshot(context: Context): List<LocalAddressSelector.Connected> = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val active = cm.activeNetwork
        cm.allNetworks.flatMap { network ->
            val capabilities = cm.getNetworkCapabilities(network) ?: return@flatMap emptyList()
            val properties = cm.getLinkProperties(network) ?: return@flatMap emptyList()
            val iface = properties.interfaceName.orEmpty()
            if (iface.isBlank()) return@flatMap emptyList()
            val defaultRoute = properties.routes.any { it.isDefaultRoute && it.gateway is Inet4Address }
            properties.linkAddresses.mapNotNull { link ->
                val ip = (link.address as? Inet4Address)?.hostAddress ?: return@mapNotNull null
                LocalAddressSelector.Connected(iface, ip,
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
                    network == active, defaultRoute)
            }
        }
    }.getOrDefault(emptyList())
    fun ips(context: Context): List<String> {
        val current = snapshot(context)
        val excluded = LocalAddressSelector.nonLanIps(current)
        return LocalAddressSelector.connectedLan(current).filterNot { it in excluded }
    }
    fun unsafeIps(context: Context): Set<String> = LocalAddressSelector.nonLanIps(snapshot(context))
}

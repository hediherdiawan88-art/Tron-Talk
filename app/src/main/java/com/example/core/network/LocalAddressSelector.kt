package com.example.core.network

/** Select by interface identity, never by private address range or final octet alone. */
object LocalAddressSelector {
    data class Address(val iface: String, val ip: String)

    data class Connected(val iface: String, val ip: String, val wifi: Boolean, val ethernet: Boolean,
        val cellular: Boolean, val vpn: Boolean, val active: Boolean, val defaultRoute: Boolean)

    /** Only Android's actual Wi-Fi/Ethernet transports are eligible for existing-LAN hosting. */
    fun connectedLan(current: List<Connected>): List<String> =
        current.filter { (it.wifi || it.ethernet) && !it.cellular && !it.vpn &&
            !blockedInterface(it.iface) && privateIpv4(it.ip) }
            .sortedWith(compareByDescending<Connected> { it.active }.thenByDescending { it.wifi }
                .thenByDescending { it.defaultRoute }.thenBy { it.iface }.thenBy { it.ip })
            .map { it.ip }.distinct()

    fun nonLanIps(current: List<Connected>): Set<String> =
        current.filter { it.cellular || it.vpn || (!it.wifi && !it.ethernet) }.map { it.ip }.toSet()

    fun privateIpv4(ip: String): Boolean {
        val n = ip.split('.').map { it.toIntOrNull() ?: return false }
        return n.size == 4 && n.all { it in 0..255 } &&
            (n[0] == 10 || n[0] == 192 && n[1] == 168 || n[0] == 172 && n[1] in 16..31)
    }
    fun apInterface(name: String): Boolean =
        name.lowercase().matches(Regex("(ap|softap|swlan|wifi_ap|wlan_ap|sap|ap_br)[_0-9]*"))
    fun wifiInterface(name: String): Boolean =
        apInterface(name) || name.lowercase().matches(Regex("(wlan|wifi|p2p|eth|rndis)[_0-9a-z-]*"))
    fun blockedInterface(name: String): Boolean =
        listOf("rmnet", "ccmni", "pdp", "wwan", "v4-rmnet", "clat", "tun", "tap", "ppp", "ipsec", "lo", "dummy", "sit", "veth", "utun").any { name.lowercase().startsWith(it) }

    fun local(current: List<Address>): List<Address> =
        current.filter { privateIpv4(it.ip) && !blockedInterface(it.iface) && wifiInterface(it.iface) }.distinct()

    /** Existing Wi-Fi station, cellular, VPN etc must not become the hotspot host. */
    fun hotspot(current: List<Address>, before: Set<Address>, excluded: Set<String>, manual: Boolean, excludedIps: Set<String> = emptySet()): Address? {
        val eligible = local(current).filter { it.iface !in excluded && it.ip !in excludedIps }
            .filterNot { it.iface.lowercase().startsWith("p2p") || it.iface.lowercase().startsWith("eth") || it.iface.lowercase().startsWith("rndis") }
        val accessPoints = eligible.filter { apInterface(it.iface) }
        val fresh = eligible.filter { it !in before }
        return if (manual) {
            accessPoints.singleOrNull() ?: eligible.singleOrNull()
        } else {
            accessPoints.filter { it !in before }.singleOrNull()
                ?: fresh.singleOrNull()
                ?: accessPoints.singleOrNull()
        }
    }
}

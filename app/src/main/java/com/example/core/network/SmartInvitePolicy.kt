package com.example.core.network

/** Validate invitations before making local network requests; no external address or wildcard. */
object SmartInvitePolicy {
    fun validAddress(ip: String): Boolean {
        val parts = ip.split('.')
        if (parts.size != 4 || parts.any { it.isEmpty() || it.any { c -> c !in '0'..'9' } }) return false
        val n = parts.map { it.toIntOrNull() ?: return false }
        return n.all { it in 0..255 } && (n[0] == 10 || n[0] == 192 && n[1] == 168 ||
            n[0] == 172 && n[1] in 16..31 || n[0] == 169 && n[1] == 254)
    }
    fun validRoomCode(code: String): Boolean = code.length in 1..8 && code.all { it.isLetterOrDigit() }
    fun validWifi(ssid: String, psk: String): Boolean =
        ssid.toByteArray(Charsets.UTF_8).size in 1..32 && ssid.none { it.code < 32 } &&
            psk.length in 8..63 && psk.all { it.code in 32..126 }
}

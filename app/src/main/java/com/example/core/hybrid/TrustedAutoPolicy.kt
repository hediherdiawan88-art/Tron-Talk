package com.example.core.hybrid

/** A session-specific local room, never stored to disk. Auto reconnect requires a verified root proof. */
data class TrustedLocalSession(val rootId: String, val endpoint: LocalRoom)
data class TrustedAutoStatus(
    val verified: Boolean = false,
    val enabled: Boolean = false,
    val relayEnabled: Boolean = false,
    val status: String = "Gabung sekali ke Host Alpha04, lalu aktifkan otomatis",
)

object TrustedAutoPolicy {
    const val MAX_RELAY_ATTEMPTS = 2
    fun mayWork(enabled: Boolean, foreground: Boolean, backgroundService: Boolean, idle: Boolean, permitted: Boolean): Boolean =
        enabled && (foreground || backgroundService) && idle && permitted

    fun retryDelayMs(failures: Int): Long =
        (3_000L * (1L shl failures.coerceIn(0, 5))).coerceAtMost(60_000L)

    fun relayAllowed(attempts: Int, localConnected: Boolean, permission: Boolean): Boolean =
        attempts < MAX_RELAY_ATTEMPTS && localConnected && permission

    fun sameRoot(expected: String, offered: String, proofValid: Boolean): Boolean =
        expected.isNotBlank() && expected == offered && proofValid
}

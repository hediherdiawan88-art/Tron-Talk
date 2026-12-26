package com.example.core.hybrid

enum class HybridMode { LOCAL_ONLY, AUTO, ONLINE_ONLY }

data class OnlineRoom(val endpoint: String, val room: String, val invite: String, val codec: String = "adpcm")
data class LocalRoom(val ip: String, val port: Int, val code: String)

data class HybridStatus(
    val mode: HybridMode = HybridMode.LOCAL_ONLY,
    val status: String = "Lokal diprioritaskan",
    val volumePtt: Boolean = false,
    val backgroundActive: Boolean = false,
    val onlineConfigured: Boolean = false,
    val nearbyStatus: String = "Discovery belum diaktifkan",
    val nearbyPeers: List<String> = emptyList(),
    val locationText: String? = null,
)

object HybridPolicy {
    fun shouldFallback(mode: HybridMode, configured: Boolean, internetValidated: Boolean,
                       manualOrHostShutdown: Boolean): Boolean =
        mode == HybridMode.AUTO && configured && internetValidated && !manualOrHostShutdown
}

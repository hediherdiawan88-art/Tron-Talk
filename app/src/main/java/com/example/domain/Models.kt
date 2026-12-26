package com.example.domain

import com.example.core.hybrid.HybridStatus
import com.example.core.hybrid.TrustedAutoStatus

enum class AppTab {
    RADIO,
    CONNECT,
    ROSTER,
    SETTINGS,
}

enum class LcdColorMode {
    GREEN,
    AMBER,
}

enum class AudioOutputMode {
    SPEAKER,
    EARPIECE,
}

enum class RadioTxState {
    STANDBY,
    TX_REQUESTING,
    TX,
    RX,
    CHANNEL_BUSY,
}

enum class ConnectionRole {
    NONE,
    HOST,
    CLIENT,
    ONLINE,
    SIMULATION,
}

enum class ConnectionState {
    DISCONNECTED,
    STARTING_HOST,
    HOST_ACTIVE,
    SCANNING,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    HOST_LOST,
    ERROR,
}

data class ChannelInfo(
    val number: Int,
    val name: String,
    val frequencyLabel: String,
) {
    companion object {
        val ALL_CHANNELS: List<ChannelInfo> = listOf(
            ChannelInfo(1, "UTAMA", "446.006"),
            ChannelInfo(2, "REGU A", "446.018"),
            ChannelInfo(3, "REGU B", "446.031"),
            ChannelInfo(4, "LOGISTIK", "446.043"),
            ChannelInfo(5, "POSKO", "446.056"),
            ChannelInfo(6, "PATROLI", "446.068"),
            ChannelInfo(7, "MEDIS", "446.081"),
            ChannelInfo(8, "DARURAT", "446.093"),
            ChannelInfo(9, "BASECAMP", "446.106"),
            ChannelInfo(10, "KENDARAAN", "446.118"),
            ChannelInfo(11, "TEKNISI", "446.131"),
            ChannelInfo(12, "EVENT", "446.143"),
            ChannelInfo(13, "TOWER", "446.156"),
            ChannelInfo(14, "TIM SAR", "446.168"),
            ChannelInfo(15, "CADANGAN", "446.181"),
            ChannelInfo(16, "BEBAS", "446.193"),
        )

        fun byNumber(num: Int): ChannelInfo {
            val safe = num.coerceIn(1, 16)
            return ALL_CHANNELS[safe - 1]
        }
    }
}

data class PeerMember(
    val id: String,
    val callSign: String,
    val channel: Int,
    val isHost: Boolean = false,
    val isSelf: Boolean = false,
    val isTalking: Boolean = false,
    val rssiBars: Int = 4,
    val latencyMs: Int = 0,
    val isSimulated: Boolean = false,
    val lastSeenMs: Long = System.currentTimeMillis(),
)

data class DiscoveredHost(
    val id: String,
    val name: String,
    val ip: String,
    val controlPort: Int,
    val audioPort: Int,
    val memberCount: Int,
    val source: String,
    val lastSeenMs: Long = System.currentTimeMillis(),
)

data class LocalChatMessage(
    val id: String,
    val senderId: String,
    val senderCallSign: String,
    val channel: Int,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val isSelf: Boolean = false,
    val isSystem: Boolean = false,
    val isSimulated: Boolean = false,
)

data class HotspotInfo(
    val active: Boolean = false,
    val isLocalOnlyHotspot: Boolean = false,
    val ssid: String = "",
    val passphrase: String = "",
    val hostIp: String = "",
    val controlPort: Int = DEFAULT_CONTROL_PORT,
    val audioPort: Int = DEFAULT_AUDIO_PORT,
    val roomCode: String = "",
    val roomName: String = "POSKO-01",
    val fallbackNote: String? = null,
    val existingLan: Boolean = false,
) {
    companion object {
        const val DEFAULT_CONTROL_PORT = 45678
        const val DEFAULT_AUDIO_PORT = 45679
        const val DEFAULT_DISCOVERY_PORT = 45677
    }
}

data class RadioSettings(
    val callSign: String = "UNIT-01",
    val volume: Float = 0.8f,
    val micSensitivity: Float = 1.0f,
    val noiseSuppression: Boolean = true,
    val audioOutput: AudioOutputMode = AudioOutputMode.SPEAKER,
    val rogerBeepEnabled: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val lcdColor: LcdColorMode = LcdColorMode.GREEN,
    val isDarkTheme: Boolean = true,
    val batterySaver: Boolean = false,
    val keepScreenOn: Boolean = true,
    val autoReconnect: Boolean = true,
    val lastHostIp: String = "",
    val lastRoomCode: String = "",
)

data class PermissionStatus(
    val hasMicrophone: Boolean = false,
    val hasCamera: Boolean = false,
    val hasNearbyWifiOrLocation: Boolean = false,
)

data class VoiceRelayStatus(
    val starting: Boolean = false,
    val active: Boolean = false,
    val downstreamIp: String = "",
    val upstreamIp: String = "",
    val ssid: String = "",
    val passphrase: String = "",
    val roomCode: String = "",
    val hopDepth: Int = 0,
    val members: Int = 0,
    val status: String = "Relay suara nonaktif",
)

data class TronTalkUiState(
    val currentTab: AppTab = AppTab.RADIO,
    val currentChannel: Int = 1,
    val radioState: RadioTxState = RadioTxState.STANDBY,
    val activeSpeakerCallSign: String? = null,
    val activeSpeakerIsSim: Boolean = false,
    val connectionRole: ConnectionRole = ConnectionRole.NONE,
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
    val connectionMessage: String = "Offline — Siap digunakan",
    val signalBars: Int = 0,
    val latencyMs: Int = 0,
    val hotspotInfo: HotspotInfo = HotspotInfo(),
    val localIpCandidates: List<String> = emptyList(),
    val discoveredHosts: List<DiscoveredHost> = emptyList(),
    val isScanningLan: Boolean = false,
    val members: List<PeerMember> = emptyList(),
    val messages: List<LocalChatMessage> = emptyList(),
    val waveform: List<Float> = List(32) { 0.04f },
    val settings: RadioSettings = RadioSettings(),
    val permissions: PermissionStatus = PermissionStatus(),
    val simulationEnabled: Boolean = false,
    val callAlertBanner: String? = null,
    val hostDisconnectAlert: String? = null,
    val snackbarEvent: String? = null,
    val codecLabel: String = "IMA-ADPCM 4:1 (16kHz)",
    val opusHardwareAvailable: Boolean = false,
    val showGuideDialog: Boolean = false,
    val showQrScanner: Boolean = false,
    val showCallSignDialog: Boolean = false,
    val hybrid: HybridStatus = HybridStatus(),
    val voiceRelay: VoiceRelayStatus = VoiceRelayStatus(),
    val trustedAuto: TrustedAutoStatus = TrustedAutoStatus(),
)

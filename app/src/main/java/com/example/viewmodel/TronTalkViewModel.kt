package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.audio.AudioCodecCapability
import com.example.core.audio.PttAudioEngine
import com.example.core.audio.RadioToneSynthesizer
import com.example.core.crypto.RoomCrypto
import com.example.core.network.HotspotManager
import com.example.core.network.LocalDiscovery
import com.example.core.network.Protocol
import com.example.core.network.WalkieClient
import com.example.core.network.WalkieHostServer
import com.example.data.PreferencesRepository
import com.example.domain.AppTab
import com.example.domain.AudioOutputMode
import com.example.domain.ChannelInfo
import com.example.domain.ConnectionRole
import com.example.domain.ConnectionState
import com.example.domain.HotspotInfo
import com.example.domain.LcdColorMode
import com.example.domain.LocalChatMessage
import com.example.domain.PeerMember
import com.example.domain.PermissionStatus
import com.example.domain.RadioSettings
import com.example.domain.RadioTxState
import com.example.domain.TronTalkUiState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

class TronTalkViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val prefs = PreferencesRepository(appContext)
    private val audioEngine = PttAudioEngine(appContext)
    private val toneSynth = RadioToneSynthesizer()
    private val hotspotManager = HotspotManager(appContext)
    private val discovery = LocalDiscovery(appContext)
    private val peerId = UUID.randomUUID().toString()

    private val _uiState = MutableStateFlow(
        TronTalkUiState(
            opusHardwareAvailable = AudioCodecCapability.hasPlatformOpusCodec(),
            localIpCandidates = Protocol.getLocalIpv4Candidates(),
        ),
    )
    val uiState: StateFlow<TronTalkUiState> = _uiState.asStateFlow()

    private var hostServer: WalkieHostServer? = null
    private var walkieClient: WalkieClient? = null
    private var simJob: Job? = null
    private var waveformDecayJob: Job? = null
    private var simBusyOverrideJob: Job? = null
    private var callAlertClearJob: Job? = null

    @Volatile
    private var pttHeld = false

    init {
        viewModelScope.launch {
            val saved = prefs.settingsFlow.first()
            _uiState.update { state ->
                state.copy(
                    settings = saved,
                    members = listOf(selfMember(saved.callSign, state.currentChannel, isHost = false)),
                )
            }
            applyAudioSettings(saved)
        }
        startIdleWaveformLoop()
    }

    private fun startIdleWaveformLoop() {
        waveformDecayJob?.cancel()
        waveformDecayJob = viewModelScope.launch {
            while (isActive) {
                delay(120L)
                val state = _uiState.value
                if (state.radioState == RadioTxState.STANDBY || state.radioState == RadioTxState.CHANNEL_BUSY) {
                    val flat = state.waveform.map { (it * 0.6f).coerceAtLeast(0.04f) }
                    if (state.waveform.any { it > 0.05f }) {
                        _uiState.update { it.copy(waveform = flat) }
                    }
                }
            }
        }
    }

    fun updatePermissions(hasMic: Boolean, hasCamera: Boolean, hasNearbyWifi: Boolean) {
        _uiState.update {
            it.copy(
                permissions = PermissionStatus(
                    hasMicrophone = hasMic,
                    hasCamera = hasCamera,
                    hasNearbyWifiOrLocation = hasNearbyWifi,
                ),
            )
        }
    }

    fun selectTab(tab: AppTab) {
        _uiState.update { it.copy(currentTab = tab) }
    }

    fun refreshLocalIps() {
        val candidates = Protocol.getLocalIpv4Candidates()
        _uiState.update { state ->
            val currentInfo = state.hotspotInfo
            val refreshedInfo = if (currentInfo.active && currentInfo.hostIp.isBlank() && candidates.isNotEmpty()) {
                currentInfo.copy(hostIp = candidates.firstOrNull { it.endsWith(".1") } ?: candidates.first())
            } else {
                currentInfo
            }
            state.copy(localIpCandidates = candidates, hotspotInfo = refreshedInfo)
        }
    }

    fun setChannel(channel: Int) {
        val clamped = ((channel - 1 + 16) % 16) + 1
        if (clamped == _uiState.value.currentChannel) return
        if (pttHeld) releasePtt()

        val s = _uiState.value.settings
        if (s.rogerBeepEnabled) toneSynth.playChannelClick(s.volume * 0.7f)
        vibrate(14L)

        _uiState.update { state ->
            val updatedMembers = state.members.map {
                if (it.isSelf) it.copy(channel = clamped) else it
            }
            state.copy(
                currentChannel = clamped,
                radioState = RadioTxState.STANDBY,
                activeSpeakerCallSign = null,
                activeSpeakerIsSim = false,
                members = updatedMembers,
            )
        }

        hostServer?.updateHostProfile(_uiState.value.settings.callSign, clamped)
        walkieClient?.updateProfile(_uiState.value.settings.callSign, clamped)
    }

    fun nextChannel() = setChannel(_uiState.value.currentChannel + 1)
    fun prevChannel() = setChannel(_uiState.value.currentChannel - 1)

    fun updateSettings(transform: (RadioSettings) -> RadioSettings) {
        val updated = transform(_uiState.value.settings)
        _uiState.update { state ->
            state.copy(
                settings = updated,
                members = state.members.map {
                    if (it.isSelf) it.copy(callSign = updated.callSign) else it
                },
            )
        }
        applyAudioSettings(updated)
        viewModelScope.launch { prefs.saveSettings(updated) }
        hostServer?.updateHostProfile(updated.callSign, _uiState.value.currentChannel)
        walkieClient?.updateProfile(updated.callSign, _uiState.value.currentChannel)
    }

    private fun applyAudioSettings(s: RadioSettings) {
        audioEngine.configure(
            volume = s.volume,
            micGain = s.micSensitivity,
            noiseSuppression = s.noiseSuppression,
            outputMode = s.audioOutput,
        )
    }

    fun setVolume(volume: Float) = updateSettings { it.copy(volume = volume.coerceIn(0f, 1f)) }
    fun setMicSensitivity(gain: Float) = updateSettings { it.copy(micSensitivity = gain.coerceIn(0.5f, 2.0f)) }
    fun toggleNoiseSuppression() = updateSettings { it.copy(noiseSuppression = !it.noiseSuppression) }
    fun setAudioOutput(mode: AudioOutputMode) = updateSettings { it.copy(audioOutput = mode) }
    fun toggleRogerBeep() = updateSettings { it.copy(rogerBeepEnabled = !it.rogerBeepEnabled) }
    fun toggleHaptics() = updateSettings { it.copy(hapticsEnabled = !it.hapticsEnabled) }
    fun setLcdColor(mode: LcdColorMode) = updateSettings { it.copy(lcdColor = mode) }
    fun toggleDarkTheme() = updateSettings { it.copy(isDarkTheme = !it.isDarkTheme) }
    fun toggleBatterySaver() = updateSettings { it.copy(batterySaver = !it.batterySaver) }
    fun toggleKeepScreenOn() = updateSettings { it.copy(keepScreenOn = !it.keepScreenOn) }
    fun toggleAutoReconnect() = updateSettings { it.copy(autoReconnect = !it.autoReconnect) }

    fun setCallSign(newCallSign: String) {
        val cleaned = newCallSign.trim().uppercase().take(12).ifBlank { "UNIT-01" }
        updateSettings { it.copy(callSign = cleaned) }
        _uiState.update { it.copy(showCallSignDialog = false, snackbarEvent = "Call sign diubah ke $cleaned") }
    }

    fun showGuideDialog(show: Boolean) = _uiState.update { it.copy(showGuideDialog = show) }
    fun showQrScanner(show: Boolean) = _uiState.update { it.copy(showQrScanner = show) }
    fun showCallSignDialog(show: Boolean) = _uiState.update { it.copy(showCallSignDialog = show) }
    fun consumeSnackbar() = _uiState.update { it.copy(snackbarEvent = null) }
    fun dismissHostDisconnectAlert() = _uiState.update { it.copy(hostDisconnectAlert = null) }

    // ---------------------------------------------------------
    // HOST MODE (LocalOnlyHotspot + Manual Hotspot Fallback)
    // ---------------------------------------------------------

    fun startHostMode(roomNameInput: String, customRoomCode: String) {
        stopAllConnections()
        val roomName = roomNameInput.trim().uppercase().take(16).ifBlank { "POSKO-01" }
        val roomCode = customRoomCode.trim().filter { it.isLetterOrDigit() }.uppercase()
            .take(8)
            .ifBlank { RoomCrypto.generateRoomCode() }

        _uiState.update {
            it.copy(
                connectionRole = ConnectionRole.HOST,
                connectionState = ConnectionState.STARTING_HOST,
                connectionMessage = "Menyiapkan Hotspot Wi-Fi lokal...",
                hostDisconnectAlert = null,
                simulationEnabled = false,
            )
        }

        hotspotManager.startHotspot { result ->
            val ip = result.hostIp.ifBlank { Protocol.getPrimaryLocalIp() }
            val info = HotspotInfo(
                active = true,
                isLocalOnlyHotspot = result.isLocalOnlyHotspot,
                ssid = result.ssid,
                passphrase = result.passphrase,
                hostIp = ip,
                controlPort = HotspotInfo.DEFAULT_CONTROL_PORT,
                audioPort = HotspotInfo.DEFAULT_AUDIO_PORT,
                roomCode = roomCode,
                roomName = roomName,
                fallbackNote = result.fallbackNote,
            )

            val server = WalkieHostServer(
                hostPeerId = peerId,
                roomName = roomName,
                roomCode = roomCode,
                callbacks = object : WalkieHostServer.Callbacks {
                    override fun onRosterChanged(members: List<PeerMember>) {
                        _uiState.update { it.copy(members = members) }
                    }

                    override fun onFloorChanged(channel: Int, speakerId: String?, speakerCallSign: String?) {
                        if (channel != _uiState.value.currentChannel) return
                        _uiState.update { state ->
                            when {
                                speakerId == null -> state.copy(
                                    radioState = RadioTxState.STANDBY,
                                    activeSpeakerCallSign = null,
                                    activeSpeakerIsSim = false,
                                )
                                speakerId == peerId -> state.copy(
                                    radioState = RadioTxState.TX,
                                    activeSpeakerCallSign = state.settings.callSign,
                                    activeSpeakerIsSim = false,
                                )
                                else -> state.copy(
                                    radioState = RadioTxState.RX,
                                    activeSpeakerCallSign = speakerCallSign,
                                    activeSpeakerIsSim = false,
                                )
                            }
                        }
                    }

                    override fun onAudioReceived(channel: Int, senderCallSign: String, encodedAudio: ByteArray) {
                        if (channel != _uiState.value.currentChannel) return
                        audioEngine.playEncodedFrame(encodedAudio) { bars ->
                            _uiState.update { it.copy(waveform = bars) }
                        }
                    }

                    override fun onCallAlertReceived(channel: Int, fromCallSign: String) {
                        if (channel == _uiState.value.currentChannel) {
                            triggerIncomingCallAlert(fromCallSign, isSim = false)
                        }
                    }

                    override fun onChatReceived(message: LocalChatMessage) {
                        appendMessage(message)
                    }

                    override fun onServerError(message: String) {
                        _uiState.update {
                            it.copy(
                                connectionState = ConnectionState.ERROR,
                                connectionMessage = message,
                                snackbarEvent = message,
                            )
                        }
                    }
                },
            )
            hostServer = server
            server.start(_uiState.value.settings.callSign, _uiState.value.currentChannel)
            discovery.registerHostService(roomName, info.controlPort)

            _uiState.update {
                it.copy(
                    connectionRole = ConnectionRole.HOST,
                    connectionState = ConnectionState.HOST_ACTIVE,
                    connectionMessage = if (ip.isNotBlank()) {
                        "Host aktif di $ip — Menunggu anggota"
                    } else {
                        "Host aktif — Aktifkan Hotspot manual jika IP belum muncul"
                    },
                    signalBars = 4,
                    latencyMs = 0,
                    hotspotInfo = info,
                    localIpCandidates = Protocol.getLocalIpv4Candidates(),
                )
            }
        }
    }

    // ---------------------------------------------------------
    // CLIENT MODE (Discovery + QR + Manual IP)
    // ---------------------------------------------------------

    fun scanLocalHosts() {
        _uiState.update { it.copy(isScanningLan = true, discoveredHosts = emptyList()) }
        discovery.startScanning(
            onHostFound = { host ->
                _uiState.update { state ->
                    val merged = (state.discoveredHosts.filterNot { it.id == host.id } + host)
                        .sortedByDescending { it.lastSeenMs }
                    state.copy(discoveredHosts = merged)
                }
            },
            onFinished = {
                _uiState.update { it.copy(isScanningLan = false) }
            },
        )
    }

    fun handleQrScanned(rawPayload: String) {
        val parsed = Protocol.parseQrPayload(rawPayload)
        if (parsed == null) {
            _uiState.update { it.copy(snackbarEvent = "QR code bukan undangan TRON TALK yang valid.") }
            return
        }
        _uiState.update { it.copy(showQrScanner = false) }
        connectToHost(parsed.hostIp, parsed.controlPort, parsed.roomCode)
    }

    fun connectToHost(hostIp: String, controlPort: Int, roomCode: String) {
        val cleanIp = hostIp.trim()
        val cleanCode = roomCode.trim().uppercase()
        if (cleanIp.isBlank() || cleanCode.isBlank()) {
            _uiState.update { it.copy(snackbarEvent = "Isi alamat IP Host dan kode ruangan terlebih dahulu.") }
            return
        }

        stopAllConnections()
        updateSettings { it.copy(lastHostIp = cleanIp, lastRoomCode = cleanCode) }

        val client = WalkieClient(
            peerId = peerId,
            callbacks = object : WalkieClient.Callbacks {
                override fun onConnected(hostIp: String, roomName: String) {
                    _uiState.update {
                        it.copy(
                            connectionRole = ConnectionRole.CLIENT,
                            connectionState = ConnectionState.CONNECTED,
                            connectionMessage = "Terhubung ke $roomName ($hostIp)",
                            signalBars = 4,
                            hostDisconnectAlert = null,
                            hotspotInfo = it.hotspotInfo.copy(hostIp = hostIp, roomName = roomName, roomCode = cleanCode),
                        )
                    }
                    vibrate(35L)
                }

                override fun onConnecting(message: String) {
                    _uiState.update {
                        it.copy(
                            connectionRole = ConnectionRole.CLIENT,
                            connectionState = ConnectionState.CONNECTING,
                            connectionMessage = message,
                        )
                    }
                }

                override fun onDisconnected(reason: String, hostShutdown: Boolean) {
                    stopTransmitImmediate()
                    val s = _uiState.value.settings
                    toneSynth.playDisconnectAlert(s.volume)
                    vibrate(90L)
                    _uiState.update {
                        it.copy(
                            connectionState = if (hostShutdown) ConnectionState.DISCONNECTED else ConnectionState.HOST_LOST,
                            connectionMessage = reason,
                            signalBars = 0,
                            radioState = RadioTxState.STANDBY,
                            activeSpeakerCallSign = null,
                            hostDisconnectAlert = reason,
                        )
                    }
                }

                override fun onLatencyUpdated(latencyMs: Int) {
                    val bars = when {
                        latencyMs <= 30 -> 4
                        latencyMs <= 80 -> 3
                        latencyMs <= 160 -> 2
                        else -> 1
                    }
                    _uiState.update { it.copy(latencyMs = latencyMs, signalBars = bars) }
                }

                override fun onRosterUpdated(members: List<PeerMember>) {
                    _uiState.update { it.copy(members = members) }
                }

                override fun onPttGranted(channel: Int) {
                    if (pttHeld && channel == _uiState.value.currentChannel) {
                        beginAudioTransmit(isHost = false)
                    } else {
                        walkieClient?.releasePtt(channel)
                    }
                }

                override fun onPttBusy(channel: Int, speakerCallSign: String) {
                    pttHeld = false
                    val s = _uiState.value.settings
                    toneSynth.playChannelBusy(s.volume)
                    vibrate(120L)
                    _uiState.update {
                        it.copy(
                            radioState = RadioTxState.CHANNEL_BUSY,
                            activeSpeakerCallSign = speakerCallSign,
                            activeSpeakerIsSim = false,
                        )
                    }
                }

                override fun onFloorChanged(channel: Int, speakerId: String?, speakerCallSign: String?) {
                    if (channel != _uiState.value.currentChannel) return
                    _uiState.update { state ->
                        when {
                            speakerId == null -> state.copy(
                                radioState = RadioTxState.STANDBY,
                                activeSpeakerCallSign = null,
                                activeSpeakerIsSim = false,
                            )
                            speakerId == peerId -> state.copy(
                                radioState = RadioTxState.TX,
                                activeSpeakerCallSign = state.settings.callSign,
                                activeSpeakerIsSim = false,
                            )
                            else -> state.copy(
                                radioState = RadioTxState.RX,
                                activeSpeakerCallSign = speakerCallSign,
                                activeSpeakerIsSim = false,
                            )
                        }
                    }
                }

                override fun onAudioReceived(channel: Int, encodedAudio: ByteArray) {
                    if (channel != _uiState.value.currentChannel) return
                    audioEngine.playEncodedFrame(encodedAudio) { bars ->
                        _uiState.update { it.copy(waveform = bars) }
                    }
                }

                override fun onCallAlertReceived(channel: Int, fromCallSign: String) {
                    if (channel == _uiState.value.currentChannel) {
                        triggerIncomingCallAlert(fromCallSign, isSim = false)
                    }
                }

                override fun onChatReceived(message: LocalChatMessage) {
                    appendMessage(message)
                }
            },
        )
        walkieClient = client
        client.connect(
            hostIp = cleanIp,
            controlPort = controlPort,
            roomCode = cleanCode,
            callSign = _uiState.value.settings.callSign,
            channel = _uiState.value.currentChannel,
            enableAutoReconnect = _uiState.value.settings.autoReconnect,
        )
    }

    // ---------------------------------------------------------
    // SIMULATION MODE (Clearly labeled SIMULASI for single-device testing)
    // ---------------------------------------------------------

    fun setSimulationMode(enabled: Boolean) {
        if (enabled) {
            stopAllConnections()
            val ch = _uiState.value.currentChannel
            val callSign = _uiState.value.settings.callSign
            val simMembers = listOf(
                selfMember(callSign, ch, isHost = false),
                PeerMember("sim-1", "SIM-BRAVO", ch, isHost = true, rssiBars = 4, latencyMs = 12, isSimulated = true),
                PeerMember("sim-2", "SIM-ALPHA", ch, isHost = false, rssiBars = 3, latencyMs = 24, isSimulated = true),
                PeerMember("sim-3", "SIM-DELTA", ((ch % 16) + 1), isHost = false, rssiBars = 3, latencyMs = 31, isSimulated = true),
            )
            _uiState.update {
                it.copy(
                    simulationEnabled = true,
                    connectionRole = ConnectionRole.SIMULATION,
                    connectionState = ConnectionState.CONNECTED,
                    connectionMessage = "SIMULASI — Demo UI tanpa koneksi Wi-Fi nyata",
                    signalBars = 4,
                    latencyMs = 14,
                    members = simMembers,
                    hostDisconnectAlert = null,
                )
            }
            appendMessage(
                LocalChatMessage(
                    id = UUID.randomUUID().toString(),
                    senderId = "sys",
                    senderCallSign = "SISTEM",
                    channel = ch,
                    text = "Mode SIMULASI aktif. Anggota & suara masuk di bawah ini hanya simulasi UI.",
                    isSystem = true,
                    isSimulated = true,
                ),
            )
            startSimulationLoop()
        } else {
            stopAllConnections()
        }
    }

    private fun startSimulationLoop() {
        simJob?.cancel()
        simJob = viewModelScope.launch {
            var tick = 0
            while (isActive && _uiState.value.simulationEnabled) {
                delay(5500L)
                tick++
                if (pttHeld || _uiState.value.radioState != RadioTxState.STANDBY) continue

                val ch = _uiState.value.currentChannel
                val speaker = if (tick % 2 == 0) "SIM-BRAVO" else "SIM-ALPHA"
                if (tick % 3 == 0) {
                    appendMessage(
                        LocalChatMessage(
                            id = UUID.randomUUID().toString(),
                            senderId = "sim-1",
                            senderCallSign = speaker,
                            channel = ch,
                            text = if (tick % 6 == 0) "Posisi aman di titik kontrol, ganti." else "Tes audio lokal channel $ch diterima jernih.",
                            isSimulated = true,
                        ),
                    )
                    continue
                }

                // Simulate RX burst with live animated waveform
                _uiState.update { state ->
                    state.copy(
                        radioState = RadioTxState.RX,
                        activeSpeakerCallSign = speaker,
                        activeSpeakerIsSim = true,
                        members = state.members.map { it.copy(isTalking = it.callSign == speaker) },
                    )
                }
                val burstStart = System.currentTimeMillis()
                while (isActive && System.currentTimeMillis() - burstStart < 2400L && _uiState.value.simulationEnabled) {
                    val phase = (System.currentTimeMillis() / 70.0)
                    val wave = List(32) { i ->
                        val base = abs(sin(phase + i * 0.42)).toFloat()
                        (base * (0.35f + Random.nextFloat() * 0.6f)).coerceIn(0.08f, 1f)
                    }
                    _uiState.update { it.copy(waveform = wave) }
                    delay(75L)
                }
                if (_uiState.value.simulationEnabled && !pttHeld) {
                    val s = _uiState.value.settings
                    if (s.rogerBeepEnabled) toneSynth.playRogerBeep(s.volume * 0.6f)
                    _uiState.update { state ->
                        state.copy(
                            radioState = RadioTxState.STANDBY,
                            activeSpeakerCallSign = null,
                            activeSpeakerIsSim = false,
                            members = state.members.map { it.copy(isTalking = false) },
                        )
                    }
                }
            }
        }
    }

    fun triggerSimBusyDemo() {
        if (!_uiState.value.simulationEnabled) return
        simBusyOverrideJob?.cancel()
        val s = _uiState.value.settings
        toneSynth.playChannelBusy(s.volume)
        vibrate(110L)
        _uiState.update {
            it.copy(
                radioState = RadioTxState.CHANNEL_BUSY,
                activeSpeakerCallSign = "SIM-BRAVO",
                activeSpeakerIsSim = true,
            )
        }
        simBusyOverrideJob = viewModelScope.launch {
            delay(2200L)
            if (!pttHeld && _uiState.value.radioState == RadioTxState.CHANNEL_BUSY) {
                _uiState.update {
                    it.copy(radioState = RadioTxState.STANDBY, activeSpeakerCallSign = null, activeSpeakerIsSim = false)
                }
            }
        }
    }

    fun stopAllConnections() {
        stopTransmitImmediate()
        simJob?.cancel()
        simJob = null
        simBusyOverrideJob?.cancel()
        simBusyOverrideJob = null
        walkieClient?.disconnect(notify = false)
        walkieClient = null
        hostServer?.stop()
        hostServer = null
        discovery.stopScanning()
        discovery.unregisterHostService()
        hotspotManager.stopHotspot()

        _uiState.update { state ->
            state.copy(
                simulationEnabled = false,
                connectionRole = ConnectionRole.NONE,
                connectionState = ConnectionState.DISCONNECTED,
                connectionMessage = "Offline — Siap digunakan",
                signalBars = 0,
                latencyMs = 0,
                radioState = RadioTxState.STANDBY,
                activeSpeakerCallSign = null,
                activeSpeakerIsSim = false,
                hotspotInfo = HotspotInfo(),
                members = listOf(selfMember(state.settings.callSign, state.currentChannel, isHost = false)),
            )
        }
    }

    // ---------------------------------------------------------
    // PUSH-TO-TALK (Half-Duplex)
    // ---------------------------------------------------------

    fun pressPtt() {
        if (pttHeld) return
        val state = _uiState.value
        val s = state.settings

        if (!state.permissions.hasMicrophone) {
            _uiState.update { it.copy(snackbarEvent = "Berikan izin mikrofon terlebih dahulu untuk PTT.") }
            return
        }

        // Half-duplex check: if someone else is already talking on this channel, show CHANNEL BUSY!
        if (state.radioState == RadioTxState.RX && state.activeSpeakerCallSign != null) {
            toneSynth.playChannelBusy(s.volume)
            vibrate(120L)
            _uiState.update { it.copy(radioState = RadioTxState.CHANNEL_BUSY) }
            return
        }

        pttHeld = true
        when (state.connectionRole) {
            ConnectionRole.HOST -> {
                val (granted, busyBy) = hostServer?.requestHostPtt(state.currentChannel) ?: (false to null)
                if (granted) {
                    beginAudioTransmit(isHost = true)
                } else {
                    pttHeld = false
                    toneSynth.playChannelBusy(s.volume)
                    vibrate(120L)
                    _uiState.update {
                        it.copy(radioState = RadioTxState.CHANNEL_BUSY, activeSpeakerCallSign = busyBy ?: "UNIT")
                    }
                }
            }

            ConnectionRole.CLIENT -> {
                if (state.connectionState != ConnectionState.CONNECTED) {
                    pttHeld = false
                    _uiState.update { it.copy(snackbarEvent = "Belum terhubung ke Host. Buka tab KONEKSI.") }
                    return
                }
                _uiState.update { it.copy(radioState = RadioTxState.TX_REQUESTING) }
                walkieClient?.requestPtt(state.currentChannel)
            }

            ConnectionRole.SIMULATION -> {
                beginAudioTransmit(isHost = false, isSimOnly = true)
            }

            ConnectionRole.NONE -> {
                // Allow local mic waveform check only if user presses PTT while offline, with clear feedback
                pttHeld = false
                _uiState.update {
                    it.copy(snackbarEvent = "Mode Offline. Mulai Host, Gabung Client, atau aktifkan SIMULASI.")
                }
            }
        }
    }

    private fun beginAudioTransmit(isHost: Boolean, isSimOnly: Boolean = false) {
        val s = _uiState.value.settings
        if (s.rogerBeepEnabled) toneSynth.playPttStart(s.volume)
        vibrate(28L)

        _uiState.update {
            it.copy(
                radioState = RadioTxState.TX,
                activeSpeakerCallSign = it.settings.callSign,
                activeSpeakerIsSim = isSimOnly,
                members = it.members.map { m -> m.copy(isTalking = m.isSelf) },
            )
        }

        val ch = _uiState.value.currentChannel
        audioEngine.startTransmit(
            onEncodedFrame = { encoded ->
                if (!isSimOnly) {
                    if (isHost) {
                        hostServer?.sendHostAudio(ch, encoded)
                    } else {
                        walkieClient?.sendAudioFrame(ch, encoded)
                    }
                }
            },
            onWaveform = { bars ->
                _uiState.update { it.copy(waveform = bars) }
            },
            onError = { err ->
                pttHeld = false
                _uiState.update {
                    it.copy(radioState = RadioTxState.STANDBY, snackbarEvent = err)
                }
            },
        )
    }

    fun releasePtt() {
        val wasTransmitting = pttHeld || _uiState.value.radioState == RadioTxState.TX ||
            _uiState.value.radioState == RadioTxState.TX_REQUESTING
        pttHeld = false
        stopTransmitImmediate()

        val state = _uiState.value
        val ch = state.currentChannel
        when (state.connectionRole) {
            ConnectionRole.HOST -> hostServer?.releaseHostPtt(ch)
            ConnectionRole.CLIENT -> walkieClient?.releasePtt(ch)
            else -> Unit
        }

        if (wasTransmitting && state.radioState == RadioTxState.TX) {
            if (state.settings.rogerBeepEnabled) toneSynth.playRogerBeep(state.settings.volume)
            vibrate(18L)
        }
        if (state.radioState != RadioTxState.RX) {
            _uiState.update { s ->
                s.copy(
                    radioState = RadioTxState.STANDBY,
                    activeSpeakerCallSign = null,
                    activeSpeakerIsSim = false,
                    members = s.members.map { it.copy(isTalking = false) },
                )
            }
        }
    }

    private fun stopTransmitImmediate() {
        audioEngine.stopTransmit()
    }

    fun sendCallAlert() {
        val state = _uiState.value
        val s = state.settings
        toneSynth.playCallAlert(s.volume)
        vibratePattern()

        when (state.connectionRole) {
            ConnectionRole.HOST -> {
                hostServer?.sendHostCallAlert(state.currentChannel)
                _uiState.update { it.copy(snackbarEvent = "Sinyal CALL dikirim ke CH ${state.currentChannel}") }
            }
            ConnectionRole.CLIENT -> {
                walkieClient?.sendCallAlert(state.currentChannel)
                _uiState.update { it.copy(snackbarEvent = "Sinyal CALL dikirim ke CH ${state.currentChannel}") }
            }
            ConnectionRole.SIMULATION -> {
                triggerIncomingCallAlert("${s.callSign} (SIMULASI)", isSim = true)
            }
            ConnectionRole.NONE -> {
                _uiState.update { it.copy(snackbarEvent = "Hubungkan ke ruangan atau aktifkan SIMULASI untuk memanggil.") }
            }
        }
    }

    private fun triggerIncomingCallAlert(fromCallSign: String, isSim: Boolean) {
        val s = _uiState.value.settings
        toneSynth.playCallAlert(s.volume)
        vibratePattern()
        callAlertClearJob?.cancel()
        val label = if (isSim) "PANGGILAN SIMULASI dari $fromCallSign" else "PANGGILAN MASUK dari $fromCallSign"
        _uiState.update { it.copy(callAlertBanner = label) }
        callAlertClearJob = viewModelScope.launch {
            delay(3600L)
            _uiState.update { it.copy(callAlertBanner = null) }
        }
    }

    fun sendLocalMessage(text: String) {
        val clean = text.trim().take(160)
        if (clean.isEmpty()) return
        val state = _uiState.value
        when (state.connectionRole) {
            ConnectionRole.HOST -> hostServer?.sendHostChat(state.currentChannel, clean)
            ConnectionRole.CLIENT -> walkieClient?.sendChat(state.currentChannel, clean)
            ConnectionRole.SIMULATION -> {
                appendMessage(
                    LocalChatMessage(
                        id = UUID.randomUUID().toString(),
                        senderId = peerId,
                        senderCallSign = state.settings.callSign,
                        channel = state.currentChannel,
                        text = clean,
                        isSelf = true,
                        isSimulated = true,
                    ),
                )
            }
            ConnectionRole.NONE -> {
                _uiState.update { it.copy(snackbarEvent = "Pesan lokal membutuhkan koneksi Host/Client atau SIMULASI.") }
            }
        }
    }

    private fun appendMessage(msg: LocalChatMessage) {
        _uiState.update { state ->
            // Ephemeral RAM-only buffer (capped to 40 messages, never saved to disk)
            val updated = (state.messages + msg).takeLast(40)
            state.copy(messages = updated)
        }
    }

    private fun selfMember(callSign: String, channel: Int, isHost: Boolean): PeerMember = PeerMember(
        id = peerId,
        callSign = callSign,
        channel = channel,
        isHost = isHost,
        isSelf = true,
        rssiBars = if (_uiState.value.signalBars > 0) _uiState.value.signalBars else 0,
        latencyMs = 0,
    )

    private fun vibrate(durationMs: Long) {
        if (!_uiState.value.settings.hapticsEnabled) return
        runCatching {
            val vibrator = getVibrator()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(durationMs)
            }
        }
    }

    private fun vibratePattern() {
        if (!_uiState.value.settings.hapticsEnabled) return
        runCatching {
            val vibrator = getVibrator()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 70, 50, 90), -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(longArrayOf(0, 70, 50, 90), -1)
            }
        }
    }

    private fun getVibrator(): Vibrator {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vm.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
    }

    fun onAppPaused() {
        // Safety requirement: always stop microphone when app leaves foreground
        if (pttHeld) releasePtt()
        else stopTransmitImmediate()
    }

    override fun onCleared() {
        super.onCleared()
        stopAllConnections()
        audioEngine.release()
    }

    fun currentChannelInfo(): ChannelInfo = ChannelInfo.byNumber(_uiState.value.currentChannel)
}

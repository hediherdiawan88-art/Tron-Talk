package com.example.viewmodel

import android.app.Application
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Network
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import com.example.core.hybrid.HybridMode
import com.example.core.hybrid.HybridPolicy
import com.example.core.hybrid.LocalRoom
import com.example.core.hybrid.TrustedLocalSession
import com.example.core.hybrid.TrustedAutoPolicy
import com.example.core.hybrid.TrustedAutoStatus
import com.example.core.hybrid.OnlineRoom
import com.example.core.hybrid.RadioForegroundService
import com.example.core.hybrid.online.InternetRelayClient
import com.example.core.hybrid.nearby.WifiDirectLink
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.audio.AudioCodecMode
import com.example.core.audio.AudioCodecCapability
import com.example.core.audio.PttAudioEngine
import com.example.core.audio.RadioToneSynthesizer
import com.example.core.crypto.RoomCrypto
import com.example.core.network.ConnectedLanNetworks
import com.example.core.network.HotspotManager
import com.example.core.network.LocalDiscovery
import com.example.core.network.Protocol
import com.example.core.network.SmartWifiJoin
import com.example.domain.DiscoveredHost
import com.example.core.network.WalkieClient
import com.example.core.network.WalkieHostServer
import com.example.core.network.VoiceRelayBridge
import com.example.domain.VoiceRelayStatus
import java.net.InetAddress
import java.net.DatagramSocket
import java.net.NetworkInterface
import java.net.Inet4Address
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
    private val relayHotspotManager = HotspotManager(appContext)
    private var voiceRelay: VoiceRelayBridge? = null
    private var relayStartJob: Job? = null
    private var relayMonitorJob: Job? = null
    private var relayEpoch = 0
    private val discovery = LocalDiscovery(appContext)
    private val smartWifi = SmartWifiJoin(appContext)
    private var smartJoinJob: Job? = null
    private val peerId = UUID.randomUUID().toString()

    private val _uiState = MutableStateFlow(
        TronTalkUiState(
            opusHardwareAvailable = AudioCodecCapability.hasPlatformOpusCodec(),
            localIpCandidates = ConnectedLanNetworks.ips(appContext),
        ),
    )
    val uiState: StateFlow<TronTalkUiState> = _uiState.asStateFlow()

    private var hostServer: WalkieHostServer? = null
    private var walkieClient: WalkieClient? = null
    private var onlineClient: InternetRelayClient? = null
    @Volatile private var configuredOnline: OnlineRoom? = null
    @Volatile private var lastLocal: LocalRoom? = null
    @Volatile private var transportEpoch = 0
    private var fallbackJob: Job? = null
    private var preferLocalJob: Job? = null
    private var lastTransportSwitch = 0L
    @Volatile private var trustedRoom: TrustedLocalSession? = null
    private var trustedAutoJob: Job? = null
    private var appVisible = false
    private var autoRelayAttempts = 0
    private var nextRelayAttempt = 0L
    private var relayStableSince = 0L

    private fun autoStatus(message: String) {
        _uiState.update { it.copy(trustedAuto = it.trustedAuto.copy(status = message)) }
    }

    private fun disableTrustedAuto(message: String, forget: Boolean = false) {
        trustedAutoJob?.cancel()
        trustedAutoJob = null
        autoRelayAttempts = 0
        nextRelayAttempt = 0L
        relayStableSince = 0L
        if (forget) trustedRoom = null
        _uiState.update {
            it.copy(trustedAuto = TrustedAutoStatus(verified = trustedRoom != null, status = message))
        }
    }

    // Explicit per-running-room opt-in. Legacy radio links remain manually usable.
    fun setTrustedAuto(enabled: Boolean) {
        if (!enabled) {
            val hadAutoRelay = _uiState.value.trustedAuto.relayEnabled
            disableTrustedAuto("Otomatis dihentikan; koneksi sekarang tetap aktif.")
            walkieClient?.setAutoReconnectEnabled(false)
            if (hadAutoRelay) stopVoiceRelayInternal()
            return
        }
        val target = trustedRoom
        if (target == null || _uiState.value.connectionRole != ConnectionRole.CLIENT ||
            _uiState.value.connectionState != ConnectionState.CONNECTED ||
            directInUse || localNetworkFor(target.endpoint.ip) == null) {
            autoStatus("Gabung ke Host Alpha04 lewat Wi-Fi lokal terlebih dahulu.")
            return
        }
        walkieClient?.setAutoReconnectEnabled(false)
        _uiState.update { it.copy(trustedAuto = it.trustedAuto.copy(enabled = true, verified = true,
            status = "Otomatis aktif · hanya ruang terverifikasi ini")) }
        startTrustedAutoMonitor()
    }

    fun setAutoRelayEnabled(enabled: Boolean) {
        if (!enabled) {
            _uiState.update { it.copy(trustedAuto = it.trustedAuto.copy(relayEnabled = false)) }
            stopVoiceRelayInternal()
            return
        }
        if (!_uiState.value.trustedAuto.enabled || !autoRelayPermission()) {
            autoStatus("Aktifkan Connect & Forget dan beri izin Wi-Fi untuk relay otomatis.")
            return
        }
        autoRelayAttempts = 0
        nextRelayAttempt = 0L
        relayStableSince = 0L
        _uiState.update { it.copy(trustedAuto = it.trustedAuto.copy(relayEnabled = true,
            status = "Otomatis aktif · relay akan dimulai saat jalur lokal siap")) }
    }

    private fun localPermission(): Boolean =
        Build.VERSION.SDK_INT < 37 || ContextCompat.checkSelfPermission(appContext, "android.permission.ACCESS_LOCAL_NETWORK") == PackageManager.PERMISSION_GRANTED

    private fun autoRelayPermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.NEARBY_WIFI_DEVICES else Manifest.permission.ACCESS_FINE_LOCATION
        return Build.VERSION.SDK_INT >= 26 && localPermission() &&
            ContextCompat.checkSelfPermission(appContext, permission) == PackageManager.PERMISSION_GRANTED
    }

    // Candidate discovery is restricted to the saved endpoint and gateways of active Wi-Fi.
    // No LAN sweep, Wi-Fi switching or association; verify root proof before sending JOIN.
    private fun trustedCandidates(target: TrustedLocalSession): List<LocalRoom> {
        val cm = appContext.getSystemService(ConnectivityManager::class.java)
        val gateways = runCatching {
            cm.allNetworks.filter { n ->
                cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            }.flatMap { n ->
                cm.getLinkProperties(n)?.routes.orEmpty().filter { it.isDefaultRoute }.mapNotNull { route ->
                    (route.gateway as? Inet4Address)?.takeIf { it.isSiteLocalAddress }?.hostAddress
                }
            }
        }.getOrDefault(emptyList())
        return (listOf(target.endpoint) + gateways.map { target.endpoint.copy(ip = it, port = HotspotInfo.DEFAULT_CONTROL_PORT) })
            .distinctBy { it.ip to it.port }.take(4)
    }

    private suspend fun findTrustedEndpoint(target: TrustedLocalSession): LocalRoom? = withContext(Dispatchers.IO) {
        trustedCandidates(target).firstOrNull { candidate ->
            val network = localNetworkFor(candidate.ip) ?: return@firstOrNull false
            runCatching {
                network.socketFactory.createSocket().use { socket ->
                    socket.connect(java.net.InetSocketAddress(candidate.ip, candidate.port), 700)
                    socket.soTimeout = 900
                    val challenge = Protocol.readJsonFrame(java.io.DataInputStream(socket.getInputStream())) ?: return@use false
                    val root = challenge.optString("rootSessionId")
                    challenge.optString("type") == "CHALLENGE" && TrustedAutoPolicy.sameRoot(target.rootId, root,
                        RoomCrypto.verifyHostProof(candidate.code, root, challenge.optString("nonce"), challenge.optString("rootProof")))
                }
            }.getOrDefault(false)
        }
    }

    private fun startTrustedAutoMonitor() {
        if (trustedAutoJob?.isActive == true) return
        trustedAutoJob = viewModelScope.launch {
            var failures = 0
            var nextAttempt = 0L
            while (isActive && _uiState.value.trustedAuto.enabled) {
                delay(2_000L)
                val target = trustedRoom ?: break
                val state = _uiState.value
                val now = android.os.SystemClock.elapsedRealtime()
                if (!TrustedAutoPolicy.mayWork(state.trustedAuto.enabled, appVisible, state.hybrid.backgroundActive,
                    !pttHeld && state.radioState == RadioTxState.STANDBY, localPermission())) {
                    if (!appVisible && !state.hybrid.backgroundActive) delay(8_000L)
                    continue
                }
                val localConnected = state.connectionRole == ConnectionRole.CLIENT && state.connectionState == ConnectionState.CONNECTED
                if (localConnected) {
                    failures = 0
                    nextAttempt = 0L
                    if (state.trustedAuto.relayEnabled) {
                        if (state.voiceRelay.active) {
                            if (relayStableSince == 0L) relayStableSince = now
                            if (now - relayStableSince > 60_000L) autoRelayAttempts = 0
                        } else if (!state.voiceRelay.starting) {
                            relayStableSince = 0L
                            if (TrustedAutoPolicy.relayAllowed(autoRelayAttempts, true, autoRelayPermission()) && now >= nextRelayAttempt) {
                                autoRelayAttempts++
                                nextRelayAttempt = now + 35_000L
                                startVoiceRelay()
                            } else if (autoRelayAttempts >= TrustedAutoPolicy.MAX_RELAY_ATTEMPTS || !autoRelayPermission()) {
                                _uiState.update { it.copy(trustedAuto = it.trustedAuto.copy(relayEnabled = false,
                                    status = "Relay otomatis dijeda; periksa STA/AP dan izin, lalu aktifkan kembali. Reconnect tetap aktif.")) }
                            }
                        }
                    }
                    continue
                }
                relayStableSince = 0L
                if (state.connectionState == ConnectionState.CONNECTING && state.connectionRole == ConnectionRole.CLIENT) continue
                if (state.connectionRole == ConnectionRole.HOST || state.connectionRole == ConnectionRole.SIMULATION ||
                    state.hybrid.mode == HybridMode.ONLINE_ONLY) continue
                if (state.connectionRole == ConnectionRole.ONLINE && state.connectionState == ConnectionState.CONNECTED &&
                    now - lastTransportSwitch < 30_000L) continue
                if (now < nextAttempt) continue
                val candidate = findTrustedEndpoint(target)
                // Recheck consent, room, activity and PTT after IO.
                val latest = _uiState.value
                if (trustedRoom?.rootId != target.rootId || !TrustedAutoPolicy.mayWork(latest.trustedAuto.enabled, appVisible,
                    latest.hybrid.backgroundActive, !pttHeld && latest.radioState == RadioTxState.STANDBY, localPermission())) continue
                if (latest.connectionRole == ConnectionRole.CLIENT && latest.connectionState == ConnectionState.CONNECTED) continue
                failures++
                nextAttempt = android.os.SystemClock.elapsedRealtime() + TrustedAutoPolicy.retryDelayMs(failures) +
                    Random.nextLong(250L, 1300L)
                if (candidate != null) {
                    autoStatus("Host terverifikasi ditemukan; menghubungkan ulang…")
                    connectLocal(candidate.ip, candidate.port, candidate.code, target.rootId)
                } else {
                    autoStatus("Menunggu ruang yang sama · sambungkan Wi-Fi yang diundang. Host baru perlu pairing manual.")
                    if (latest.hybrid.mode == HybridMode.AUTO && latest.connectionRole != ConnectionRole.ONLINE && internetValidated()) {
                        configuredOnline?.let { connectOnline(it, preserveTrustedAuto = true) }
                    }
                }
            }
        }
    }

    private var locationSignal: CancellationSignal? = null
    private var locationEpoch = 0
    private var pendingPttTimeout: Job? = null
    private var txLimitJob: Job? = null

    private var directHostRequested = false
    private var directRoomName = "DIRECT-01"
    private var directRoomCode = ""
    private var directInUse = false
    private val wifiDirectLink by lazy {
        WifiDirectLink(appContext, object : WifiDirectLink.Listener {
            override fun onConnection(connection: WifiDirectLink.Connection) {
                if (directHostRequested && connection.groupOwner) {
                    startLanHost(directRoomName, directRoomCode, connection.groupOwnerIp)
                    directInUse = true
                } else if (!directHostRequested && !connection.groupOwner) {
                    connectToHost(connection.groupOwnerIp, HotspotInfo.DEFAULT_CONTROL_PORT, directRoomCode)
                    directInUse = true
                } else reportHybridStatus("Peran grup Wi-Fi Direct berbeda dari pilihan; gunakan LAN manual.")
            }
            override fun onStatus(status: String) { reportHybridStatus(status) }
            override fun onDisconnected() {
                if (directInUse && _uiState.value.connectionRole in listOf(ConnectionRole.HOST, ConnectionRole.CLIENT)) {
                    directInUse = false
                    stopAllConnections()
                    reportHybridStatus("Grup Wi-Fi Direct terputus")
                    maybeFallback(false)
                }
            }
        })
    }
    fun hostWifiDirect(name: String, code: String) {
        directHostRequested = true; directRoomName = name; directRoomCode = code
        stopAllConnections()
        wifiDirectLink.host()
    }
    fun joinWifiDirect(address: String, code: String) {
        if (code.isBlank()) { reportHybridStatus("Masukkan kode ruangan Host terlebih dahulu"); return }
        directHostRequested = false; directRoomCode = code
        stopAllConnections()
        wifiDirectLink.join(address)
    }
    fun disconnectWifiDirect() {
        directInUse = false
        wifiDirectLink.disconnect()
        stopAllConnections()
    }

    private fun hybridUpdate(change: (com.example.core.hybrid.HybridStatus) -> com.example.core.hybrid.HybridStatus) {
        _uiState.update { it.copy(hybrid = change(it.hybrid)) }
    }

    fun reportHybridStatus(message: String) = hybridUpdate { it.copy(status = message) }
    fun setVolumePtt(enabled: Boolean) {
        if (!enabled) releasePtt()
        hybridUpdate { it.copy(volumePtt = enabled) }
    }
    fun setBackgroundActive(enabled: Boolean) = hybridUpdate { it.copy(backgroundActive = enabled) }
    fun setBackgroundEnabled(enabled: Boolean) {
        if (!enabled) {
            appContext.stopService(Intent(appContext, RadioForegroundService::class.java))
            setBackgroundActive(false)
            return
        }
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            reportHybridStatus("Izin mikrofon diperlukan. Aktifkan dari layar aplikasi.")
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            reportHybridStatus("Izinkan notifikasi radio aktif terlebih dahulu.")
            return
        }
        runCatching {
            ContextCompat.startForegroundService(appContext,
                Intent(appContext, RadioForegroundService::class.java).setAction(RadioForegroundService.ACTION_START))
        }.onFailure { reportHybridStatus("Layanan ditolak Android; aktifkan saat aplikasi terbuka.") }
    }
    private fun internetValidated(): Boolean {
        val cm = appContext.getSystemService(ConnectivityManager::class.java)
        return cm.allNetworks.any { n ->
            cm.getNetworkCapabilities(n)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        }
    }
    fun configureHybrid(mode: HybridMode, endpoint: String, room: String, invite: String, codec: String = "adpcm") {
        if (mode != HybridMode.LOCAL_ONLY) {
            val uri = runCatching { java.net.URI(endpoint.trim()) }.getOrNull()
            if (uri?.scheme != "wss" || uri.host.isNullOrBlank() || uri.userInfo != null ||
                uri.fragment != null || uri.query != null || uri.path != "/radio" || codec !in listOf("adpcm", "opus") || !room.matches(Regex("[A-Za-z0-9_-]{1,64}")) ||
                !invite.matches(Regex("[A-Za-z0-9_-]{43,128}"))) {
                reportHybridStatus("Endpoint WSS, ID ruangan dan token undangan kuat diperlukan.")
                return
            }
            if (codec == "opus" && !AudioCodecCapability.hasPlatformOpusCodec()) {
                reportHybridStatus("Perangkat tidak mendukung Opus native. Pilih ruangan ADPCM."); return
            }
            configuredOnline = OnlineRoom(endpoint.trim(), room, invite, codec)
        } else {
            configuredOnline = null
            fallbackJob?.cancel()
            if (_uiState.value.connectionRole == ConnectionRole.ONLINE) resetConnections(_uiState.value.trustedAuto.enabled)
        }
        hybridUpdate { it.copy(mode = mode, onlineConfigured = configuredOnline != null, status =
            when(mode) { HybridMode.LOCAL_ONLY -> "Lokal saja"; HybridMode.AUTO -> "Auto: utamakan lokal, fallback bila Host hilang"; HybridMode.ONLINE_ONLY -> "Online siap dihubungkan" }) }
        if (mode == HybridMode.ONLINE_ONLY) configuredOnline?.let { connectOnline(it) }
        else if (mode == HybridMode.AUTO && _uiState.value.connectionRole == ConnectionRole.NONE) {
            val local = lastLocal
            if (local != null) connectToHost(local.ip, local.port, local.code)
            else reportHybridStatus("Auto siap. Hubungkan LAN dahulu, atau tekan Hubungkan Online.")
        }
    }
    private fun localPrefixMatches(a: ByteArray, b: ByteArray, bits: Int): Boolean {
        if (a.size != b.size || bits !in 0..a.size*8) return false
        for (i in a.indices) {
            val n = (bits - i*8).coerceIn(0, 8)
            if (n == 0) return true
            val mask = (0xff shl (8-n)) and 0xff
            if ((a[i].toInt() and mask) != (b[i].toInt() and mask)) return false
        }
        return true
    }
    private fun localNetworkFor(ip: String): Network? {
        smartWifi.network?.takeIf { smartWifi.hasRoute(it, ip) }?.let { return it }
        val cm = appContext.getSystemService(ConnectivityManager::class.java)
        val address = runCatching { java.net.InetAddress.getByName(ip) }.getOrNull() ?: return null
        val candidates = cm.allNetworks.filter { n ->
            val cap = cm.getNetworkCapabilities(n)
            (cap?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true || cap?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true) &&
                cap?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) != true && cap?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true
        }
        return candidates.firstOrNull { n ->
            cm.getLinkProperties(n)?.linkAddresses?.any { la ->
                localPrefixMatches(la.address.address, address.address, la.prefixLength)
            } == true
        }
    }
    /** Relay is still a normal authenticated CLIENT. It never creates a second Host room. */
    fun startVoiceRelay(manualHotspot: Boolean = false) {
        val state = _uiState.value
        val local = lastLocal
        if (state.connectionRole != ConnectionRole.CLIENT || state.connectionState != ConnectionState.CONNECTED || local == null) {
            reportHybridStatus("Gabung ke Host lokal terlebih dahulu sebelum mengaktifkan relay.")
            return
        }
        if (state.voiceRelay.active || state.voiceRelay.starting) return
        val upstreamNetwork = localNetworkFor(local.ip)
        if (upstreamNetwork == null) {
            reportHybridStatus("Relay memerlukan jalur Wi-Fi upstream yang masih terhubung (bukan seluler/VPN).")
            return
        }
        stopVoiceRelayInternal()
        val epoch = ++relayEpoch
        val clientEpoch = transportEpoch
        _uiState.update { it.copy(voiceRelay = VoiceRelayStatus(starting = true, upstreamIp = local.ip, status = "Menyiapkan dua jalur Wi-Fi…")) }
        fun available(): Boolean = epoch == relayEpoch && clientEpoch == transportEpoch &&
            _uiState.value.connectionRole == ConnectionRole.CLIENT &&
            _uiState.value.connectionState == ConnectionState.CONNECTED &&
            localNetworkFor(local.ip) == upstreamNetwork

        fun onApReady(result: HotspotManager.HotspotResult) {
            if (epoch != relayEpoch) return
            if (!result.success || result.hostIp.isBlank()) {
                stopVoiceRelayInternal(result.fallbackNote ?: "IP hotspot relay belum ditemukan.")
                return
            }
            if (!available()) {
                stopVoiceRelayInternal("Wi-Fi upstream terputus saat hotspot dinyalakan. HP perlu Wi-Fi STA + AP bersamaan.")
                return
            }
            val upstream = runCatching { InetAddress.getByName(local.ip) }.getOrNull()
            val downstream = runCatching { InetAddress.getByName(result.hostIp) }.getOrNull()
            val cm = appContext.getSystemService(ConnectivityManager::class.java)
            val upstreamLinks = cm.getLinkProperties(upstreamNetwork)?.linkAddresses?.filter { it.address is Inet4Address }.orEmpty()
            val downLinks = downstream?.let { address ->
                runCatching { NetworkInterface.getByInetAddress(address)?.interfaceAddresses.orEmpty() }.getOrDefault(emptyList())
            }.orEmpty()
            val overlap = upstream == null || downstream == null || upstream == downstream || upstreamLinks.isEmpty() ||
                upstreamLinks.any { localPrefixMatches(it.address.address, downstream.address, it.prefixLength) } ||
                downLinks.any { it.address is Inet4Address && localPrefixMatches(it.address.address, upstream.address, it.networkPrefixLength.toInt()) }
            if (overlap || upstream == null || downstream == null) {
                stopVoiceRelayInternal("Subnet Wi-Fi upstream dan hotspot relay bertumpuk; gunakan dua jaringan lokal yang berbeda.")
                return
            }
            val bridge = VoiceRelayBridge(
                relayId = peerId,
                downstreamAddress = downstream,
                upstreamAddress = upstream,
                upstreamControlPort = local.port,
                requestedControlPort = HotspotInfo.DEFAULT_CONTROL_PORT,
                requestedAudioPort = HotspotInfo.DEFAULT_AUDIO_PORT,
                makeUpstreamTcp = { upstreamNetwork.socketFactory.createSocket() },
                makeUpstreamUdp = { DatagramSocket().apply { try { upstreamNetwork.bindSocket(this) } catch (e: Exception) { close(); throw e } } },
                listener = { message, members ->
                    viewModelScope.launch {
                        if (epoch == relayEpoch) {
                            if (message.contains("berhenti")) stopVoiceRelayInternal(message)
                            else _uiState.update { it.copy(voiceRelay = it.voiceRelay.copy(members = members, status = message)) }
                        }
                    }
                },
            )
            voiceRelay = bridge
            relayStartJob = viewModelScope.launch {
                val error = withContext(Dispatchers.IO) { runCatching { bridge.start() }.exceptionOrNull() }
                if (epoch != relayEpoch) { bridge.close(); return@launch }
                if (error != null || !available()) {
                    stopVoiceRelayInternal("Relay gagal: " + (error?.message ?: "jalur Wi-Fi upstream hilang"))
                    return@launch
                }
                _uiState.update { it.copy(voiceRelay = VoiceRelayStatus(
                    active = true, downstreamIp = result.hostIp, upstreamIp = local.ip,
                    ssid = result.ssid, passphrase = result.passphrase, roomCode = local.code,
                    hopDepth = bridge.hopDepth, status = "RELAY AKTIF · hop ${bridge.hopDepth}",
                )) }
                relayMonitorJob = viewModelScope.launch {
                    while (isActive && epoch == relayEpoch) {
                        delay(1500)
                        val stillAssigned = Protocol.getLocalIpv4Candidates().contains(result.hostIp)
                        if (!available() || !stillAssigned) {
                            stopVoiceRelayInternal("Relay dihentikan: koneksi upstream atau hotspot downstream hilang.")
                            break
                        }
                    }
                }
            }
        }
        if (manualHotspot) onApReady(relayHotspotManager.manualHotspot())
        else relayHotspotManager.startHotspot(::onApReady)
    }

    fun stopVoiceRelay() {
        _uiState.update { it.copy(trustedAuto = it.trustedAuto.copy(relayEnabled = false)) }
        stopVoiceRelayInternal()
    }

    private fun stopVoiceRelayInternal(message: String = "Relay suara nonaktif") {
        relayEpoch++
        relayStartJob?.cancel()
        relayStartJob = null
        relayMonitorJob?.cancel()
        relayMonitorJob = null
        voiceRelay?.close()
        voiceRelay = null
        relayHotspotManager.stopHotspot()
        _uiState.update { it.copy(voiceRelay = VoiceRelayStatus(status = message)) }
    }

    private fun startPreferLocalMonitor(epoch: Int) {
        preferLocalJob?.cancel()
        if (_uiState.value.trustedAuto.enabled) return
        preferLocalJob = viewModelScope.launch {
            while (isActive && epoch == transportEpoch && _uiState.value.hybrid.mode == HybridMode.AUTO) {
                delay(15000L)
                val local = lastLocal ?: continue
                val st = _uiState.value
                if (st.connectionRole != ConnectionRole.ONLINE || st.connectionState != ConnectionState.CONNECTED ||
                    st.radioState != RadioTxState.STANDBY || pttHeld ||
                    android.os.SystemClock.elapsedRealtime() - lastTransportSwitch < 30000L) continue
                val network = localNetworkFor(local.ip) ?: continue
                val reachable = withContext(Dispatchers.IO) {
                    runCatching {
                        network.socketFactory.createSocket().use { socket ->
                            socket.connect(java.net.InetSocketAddress(local.ip, local.port), 700)
                            socket.soTimeout = 1000
                            val input = java.io.DataInputStream(socket.getInputStream())
                            Protocol.readJsonFrame(input)?.optString("type") == "CHALLENGE"
                        }
                    }.getOrDefault(false)
                }
                if (reachable && epoch == transportEpoch && !pttHeld && _uiState.value.radioState == RadioTxState.STANDBY) {
                    // Real local authentication still occurs on connect; no microphone is started.
                    preferLocalJob = null
                    reportHybridStatus("Host lokal tersedia kembali; memulai sambungan lokal.")
                    connectToHost(local.ip, local.port, local.code)
                    return@launch
                }
            }
        }
    }

    fun connectConfiguredOnline() {
        configuredOnline?.let { connectOnline(it) }
            ?: reportHybridStatus("Konfigurasikan WSS dan token ruangan dahulu.")
    }
    fun returnToLocal() {
        val local = lastLocal
        if (local == null) {
            reportHybridStatus("Belum ada Host lokal. Gunakan menu Koneksi.")
            selectTab(AppTab.CONNECT)
        } else connectToHost(local.ip, local.port, local.code)
    }

    private fun maybeFallback(hostShutdown: Boolean) {
        val state = _uiState.value
        if (!HybridPolicy.shouldFallback(state.hybrid.mode, configuredOnline != null, internetValidated(), hostShutdown)) return
        val target = configuredOnline ?: return
        if (fallbackJob?.isActive == true) return
        val epoch = transportEpoch
        fallbackJob = viewModelScope.launch {
            delay(1400L)
            if (epoch != transportEpoch || _uiState.value.connectionState == ConnectionState.CONNECTED ||
                _uiState.value.hybrid.mode != HybridMode.AUTO || !internetValidated()) return@launch
            reportHybridStatus("Host lokal hilang. Beralih ke ruangan online yang sudah dipilih.")
            fallbackJob = null
            connectOnline(target)
        }
    }
    private fun connectOnline(target: OnlineRoom, preserveTrustedAuto: Boolean = false) {
        if (!internetValidated()) { reportHybridStatus("Internet belum tervalidasi. Mode lokal tetap tersedia."); return }
        resetConnections(preserveTrustedAuto)
        val epoch = transportEpoch
        _uiState.update { it.copy(connectionRole = ConnectionRole.ONLINE, connectionState = ConnectionState.CONNECTING,
            connectionMessage = "Menghubungkan relay WSS...", signalBars = 0) }
        val c = InternetRelayClient(peerId, object : WalkieClient.Callbacks {
            override fun onConnected(hostIp: String, roomName: String) {
                if (epoch != transportEpoch) return
                val mode = if (target.codec == "opus") AudioCodecMode.OPUS_V2 else AudioCodecMode.ADPCM_V1
                // Relay confirms room-wide codec before announcing JOIN_OK.
                if (!audioEngine.selectCodec(mode, confirmedByAllPeers = true)) {
                    viewModelScope.launch { stopAllConnections(); reportHybridStatus("Codec native tidak tersedia. Gabung ke ruang ADPCM.") }
                    return
                }
                _uiState.update { it.copy(codecLabel = audioEngine.currentCodecLabel(), connectionRole = ConnectionRole.ONLINE, connectionState = ConnectionState.CONNECTED,
                    connectionMessage = "ONLINE · $roomName", signalBars = 4, hostDisconnectAlert = null,
                    hotspotInfo = it.hotspotInfo.copy(roomName = roomName)) }
                lastTransportSwitch = android.os.SystemClock.elapsedRealtime()
                reportHybridStatus("Online terhubung")
                viewModelScope.launch { if(epoch == transportEpoch) startPreferLocalMonitor(epoch) }
            }
            override fun onConnecting(message: String) {
                if (epoch != transportEpoch) return
                _uiState.update { it.copy(connectionRole = ConnectionRole.ONLINE, connectionState = ConnectionState.CONNECTING, connectionMessage = message, signalBars = 0) }
            }
            override fun onDisconnected(reason: String, hostShutdown: Boolean) {
                if (epoch != transportEpoch) return
                pttHeld = false; stopTransmitImmediate(); audioEngine.resetPlayback()
                _uiState.update { it.copy(connectionState = ConnectionState.HOST_LOST, connectionMessage = reason,
                    signalBars = 0, radioState = RadioTxState.STANDBY, activeSpeakerCallSign = null) }
                reportHybridStatus(reason)
                val local = lastLocal
                if (!hostShutdown && !_uiState.value.trustedAuto.enabled && _uiState.value.hybrid.mode == HybridMode.AUTO && local != null && !internetValidated()) {
                    viewModelScope.launch {
                        if (epoch == transportEpoch) {
                            reportHybridStatus("Internet hilang; mencoba kembali Host lokal.")
                            connectToHost(local.ip, local.port, local.code)
                        }
                    }
                }
            }
            override fun onLatencyUpdated(latencyMs: Int) {
                if (epoch != transportEpoch) return
                _uiState.update { it.copy(latencyMs = latencyMs, signalBars = when { latencyMs < 80 -> 4; latencyMs < 160 -> 3; latencyMs < 300 -> 2; else -> 1 }) }
            }
            override fun onRosterUpdated(members: List<PeerMember>) {
                if (epoch == transportEpoch) _uiState.update { it.copy(members = members) }
            }
            override fun onPttGranted(channel: Int) {
                if (epoch != transportEpoch) return
                if (pttHeld && channel == _uiState.value.currentChannel) beginAudioTransmit(isHost = false)
                else onlineClient?.releasePtt(channel)
            }
            override fun onPttBusy(channel: Int, speakerCallSign: String) {
                if (epoch != transportEpoch) return
                pttHeld = false; stopTransmitImmediate()
                _uiState.update { it.copy(radioState = RadioTxState.CHANNEL_BUSY, activeSpeakerCallSign = speakerCallSign) }
                toneSynth.playChannelBusy(_uiState.value.settings.volume)
            }
            override fun onFloorChanged(channel: Int, speakerId: String?, speakerCallSign: String?) {
                if (epoch != transportEpoch || channel != _uiState.value.currentChannel) return
                if (speakerId == null && pttHeld && _uiState.value.radioState == RadioTxState.TX) {
                    pttHeld = false; stopTransmitImmediate()
                }
                if (speakerId == null || speakerId == peerId) audioEngine.resetPlayback()
                _uiState.update { it.copy(radioState = when(speakerId) { null -> RadioTxState.STANDBY; peerId -> RadioTxState.TX; else -> RadioTxState.RX },
                    activeSpeakerCallSign = speakerCallSign, activeSpeakerIsSim = false) }
            }
            override fun onAudioReceived(channel: Int, encodedAudio: ByteArray, seq: Int, senderHash: Int) {
                if (epoch == transportEpoch && channel == _uiState.value.currentChannel && !pttHeld)
                    audioEngine.playEncodedFrame(encodedAudio, seq, senderHash) { bars -> _uiState.update { it.copy(waveform = bars) } }
            }
            override fun onCallAlertReceived(channel: Int, fromCallSign: String) {
                if (epoch == transportEpoch && channel == _uiState.value.currentChannel) triggerIncomingCallAlert(fromCallSign, false)
            }
            override fun onChatReceived(message: LocalChatMessage) { if (epoch == transportEpoch) appendMessage(message) }
        })
        onlineClient = c
        c.connect(target.endpoint, target.room, target.invite, _uiState.value.settings.callSign,
            _uiState.value.currentChannel, _uiState.value.settings.autoReconnect, target.codec)
    }

    // Location is opt-in, one shot, approximate only, never published until user presses Share.
    fun previewLocation() {
        clearLocation()
        val epoch = ++locationEpoch
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            reportHybridStatus("Izin lokasi perkiraan diperlukan."); return
        }
        val manager = appContext.getSystemService(LocationManager::class.java)
        fun storeLocation(loc: android.location.Location?) {
            if (epoch != locationEpoch) return
            val age = if (loc == null) Long.MAX_VALUE else android.os.SystemClock.elapsedRealtimeNanos() - loc.elapsedRealtimeNanos
            if (loc == null || age < 0 || age > 120_000_000_000L) {
                reportHybridStatus("Lokasi segar tidak tersedia; tidak ada data yang dibagikan."); return
            }
            val text = String.format(Locale.US, "%.2f, %.2f", loc.latitude, loc.longitude)
            hybridUpdate { it.copy(locationText = text, status = "Pratinjau lokasi perkiraan; belum dibagikan") }
        }
        val provider = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .firstOrNull { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        if (provider == null) { reportHybridStatus("Aktifkan layanan lokasi untuk pratinjau."); return }
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                val signal = CancellationSignal(); locationSignal = signal
                manager.getCurrentLocation(provider, signal, ContextCompat.getMainExecutor(appContext)) { storeLocation(it) }
                viewModelScope.launch { delay(15000); if (locationEpoch == epoch && _uiState.value.hybrid.locationText == null) {
                    clearLocation(); reportHybridStatus("Waktu pencarian lokasi habis.")
                } }
            } else storeLocation(manager.getLastKnownLocation(provider))
        } catch (_: Exception) { reportHybridStatus("Lokasi tidak dapat dibaca.") }
    }
    fun clearLocation() { locationEpoch++; locationSignal?.cancel(); locationSignal = null; hybridUpdate { it.copy(locationText = null) } }
    fun sharePreviewLocation() {
        val st = _uiState.value
        val loc = st.hybrid.locationText ?: return
        if (st.connectionRole !in listOf(ConnectionRole.HOST, ConnectionRole.CLIENT, ConnectionRole.ONLINE) ||
            st.connectionState !in listOf(ConnectionState.CONNECTED, ConnectionState.HOST_ACTIVE)) {
            reportHybridStatus("Hubungkan ruangan nyata sebelum berbagi lokasi."); return
        }
        sendLocalMessage("[LOKASI PERKIRAAN] $loc")
        clearLocation()
        reportHybridStatus("Lokasi dikirim sebagai pesan channel; bukan pelacakan terus-menerus.")
    }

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
        val candidates = ConnectedLanNetworks.ips(appContext)
        _uiState.update { state -> state.copy(localIpCandidates = candidates) }
    }

    fun setChannel(channel: Int) {
        val clamped = ((channel - 1 + 16) % 16) + 1
        if (clamped == _uiState.value.currentChannel) return
        if (pttHeld) releasePtt()
        audioEngine.resetPlayback()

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
        onlineClient?.updateProfile(_uiState.value.settings.callSign, clamped)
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
        onlineClient?.updateProfile(updated.callSign, _uiState.value.currentChannel)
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
        val lan = ConnectedLanNetworks.ips(appContext).firstOrNull()
        if (lan != null) startHostInternal(roomNameInput, customRoomCode, false, lan, true)
        else {
            val manual = hotspotManager.manualHotspot()
            if (manual.success) startHostInternal(roomNameInput, customRoomCode, false, manual.hostIp)
            else startHostHotspot(roomNameInput, customRoomCode)
        }
    }

    fun startHostHotspot(roomNameInput: String, customRoomCode: String) =
        startHostInternal(roomNameInput, customRoomCode, true)

    fun startManualHotspotHost(roomName: String, code: String) {
        val result = hotspotManager.manualHotspot()
        if (!result.success) { reportHybridStatus(result.fallbackNote.orEmpty()); return }
        startHostInternal(roomName, code, false, result.hostIp)
    }

    fun startLanHost(roomName: String, code: String, explicitIp: String? = null) {
        val ip = explicitIp ?: ConnectedLanNetworks.ips(appContext).firstOrNull()
        if (ip.isNullOrBlank()) { reportHybridStatus("Sambungkan HP ke router Wi-Fi lokal terlebih dahulu."); return }
        startHostInternal(roomName, code, false, ip, true)
    }

    private fun startHostInternal(roomNameInput: String, customRoomCode: String, useHotspot: Boolean, explicitIp: String = "", existingLan: Boolean = false) {
        stopAllConnections()
        val epoch = transportEpoch
        val roomName = roomNameInput.trim().uppercase().take(16).ifBlank { "POSKO-01" }
        val roomCode = customRoomCode.trim().filter { it.isLetterOrDigit() }.uppercase()
            .take(8)
            .ifBlank { RoomCrypto.generateRoomCode() }

        _uiState.update {
            it.copy(
                connectionRole = ConnectionRole.HOST,
                connectionState = ConnectionState.STARTING_HOST,
                connectionMessage = if (useHotspot) "Menyiapkan Hotspot Wi-Fi lokal..." else if (existingLan) "Menyiapkan Host pada Wi-Fi LAN yang ada..." else "Menyiapkan Host hotspot manual...",
                hostDisconnectAlert = null,
                simulationEnabled = false,
            )
        }

        fun startServer(result: HotspotManager.HotspotResult) {
            if (epoch != transportEpoch) return
            val ip = result.hostIp
            if (!result.success || ip.isBlank()) {
                _uiState.update { it.copy(connectionState = ConnectionState.ERROR, connectionMessage = result.fallbackNote ?: "IP hotspot belum tersedia. Aktifkan hotspot manual atau LAN.", snackbarEvent = result.fallbackNote) }
                return
            }
            val info = HotspotInfo(
                active = true,
                isLocalOnlyHotspot = result.isLocalOnlyHotspot,
                existingLan = existingLan,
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
                bindIp = ip,
                callbacks = object : WalkieHostServer.Callbacks {
                    override fun onRosterChanged(members: List<PeerMember>) {
                        if (epoch != transportEpoch) return
                        _uiState.update { it.copy(members = members) }
                    }

                    override fun onFloorChanged(channel: Int, speakerId: String?, speakerCallSign: String?) {
                        if (epoch != transportEpoch) return
                        if (channel != _uiState.value.currentChannel) return
                        if (speakerId == null || speakerId == peerId) audioEngine.resetPlayback()
                        if (speakerId == null && pttHeld && _uiState.value.radioState == RadioTxState.TX) {
                            pttHeld = false; stopTransmitImmediate()
                        }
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

                    override fun onAudioReceived(channel: Int, senderCallSign: String, encodedAudio: ByteArray, seq: Int, senderHash: Int) {
                        if (epoch != transportEpoch) return
                        if (channel != _uiState.value.currentChannel) return
                        audioEngine.playEncodedFrame(encodedAudio, seq, senderHash) { bars ->
                            _uiState.update { it.copy(waveform = bars) }
                        }
                    }

                    override fun onCallAlertReceived(channel: Int, fromCallSign: String) {
                        if (epoch != transportEpoch) return
                        if (channel == _uiState.value.currentChannel) {
                            triggerIncomingCallAlert(fromCallSign, isSim = false)
                        }
                    }

                    override fun onChatReceived(message: LocalChatMessage) {
                        if (epoch != transportEpoch) return
                        appendMessage(message)
                    }

                    override fun onServerError(message: String) {
                        if (epoch != transportEpoch) return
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
                    localIpCandidates = ConnectedLanNetworks.ips(appContext),
                )
            }
        }
        if (useHotspot) hotspotManager.startHotspot(::startServer)
        else startServer(HotspotManager.HotspotResult(success = true, hostIp = explicitIp,
            fallbackNote = if (existingLan) "Anggota bergabung ke Wi-Fi/router yang sama. Hotspot baru tidak dibuat." else "Anggota bergabung ke hotspot manual HP ini."))
    }

    // ---------------------------------------------------------
    // CLIENT MODE (Discovery + QR + Manual IP)
    // ---------------------------------------------------------

    fun scanLocalHosts() {
        if (_uiState.value.connectionRole != ConnectionRole.NONE && _uiState.value.connectionState != ConnectionState.HOST_LOST && _uiState.value.connectionState != ConnectionState.ERROR && _uiState.value.connectionState != ConnectionState.DISCONNECTED) return
        if (!localPermission() || _uiState.value.isScanningLan) return
        _uiState.update { it.copy(isScanningLan = true, discoveredHosts = emptyList()) }
        discovery.startScanning(
            onHostFound = { host ->
                if (com.example.core.network.SmartInvitePolicy.validAddress(host.ip) && host.controlPort in 1..65535 && localNetworkFor(host.ip) != null) _uiState.update { state ->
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

    /** Prefer a verified running session; otherwise expose only nearby room choices. */
    fun smartConnect() {
        if (_uiState.value.connectionState in listOf(ConnectionState.CONNECTED, ConnectionState.HOST_ACTIVE, ConnectionState.CONNECTING)) return
        val target = trustedRoom
        if (target == null) {
            scanLocalHosts()
            return
        }
        if (smartJoinJob?.isActive == true) return
        smartJoinJob = viewModelScope.launch {
            val epoch = transportEpoch
            val endpoint = findTrustedEndpoint(target)
            if (epoch != transportEpoch) return@launch
            if (endpoint == null) {
                reportHybridStatus("Ruang lama belum ditemukan; pilih Wi-Fi yang diundang.")
                scanLocalHosts()
            } else connectLocal(endpoint.ip, endpoint.port, endpoint.code, target.rootId)
        }
    }

    fun handleQrScanned(rawPayload: String) {
        val parsed = Protocol.parseQrPayload(rawPayload)
        if (parsed == null) {
            _uiState.update { it.copy(snackbarEvent = "QR code bukan undangan TRON TALK yang valid.") }
            return
        }
        _uiState.update { it.copy(showQrScanner = false) }
        if (!localPermission()) {
            _uiState.update { it.copy(snackbarEvent = "Izinkan jaringan lokal terlebih dahulu, lalu scan kembali.") }
            return
        }
        if (parsed.ssid.isBlank()) {
            val net = localNetworkFor(parsed.hostIp)
            if (net == null) {
                _uiState.update { it.copy(snackbarEvent = "Sambungkan HP ke Wi-Fi yang sama dengan Host, lalu scan QR ulang.") }
                return
            }
            connectLocal(parsed.hostIp, parsed.controlPort, parsed.roomCode, null, net, keepWifi = net == smartWifi.network, smartOptIn = true)
            return
        }
        // On legacy Android or missing consent: leave user in control of Wi-Fi settings.
        if (Build.VERSION.SDK_INT < 29) {
            _uiState.update { it.copy(snackbarEvent = "Android ini membutuhkan pilihan Wi-Fi manual. Sambung hotspot Host lalu masukkan kode ruang.") }
            return
        }
        resetConnections(false)
        _uiState.update { it.copy(connectionRole = ConnectionRole.CLIENT, connectionState = ConnectionState.CONNECTING,
            connectionMessage = "Meminta Android menyambung Wi-Fi undangan…") }
        smartWifi.request(parsed.ssid, parsed.passphrase, parsed.hostIp,
            onReady = { network ->
                connectLocal(parsed.hostIp, parsed.controlPort, parsed.roomCode, null, network, keepWifi = true, smartOptIn = true)
            },
            onFailure = { message ->
                _uiState.update { state ->
                    if (state.connectionState == ConnectionState.CONNECTING) state.copy(connectionState = ConnectionState.ERROR,
                        connectionMessage = message, snackbarEvent = message) else state.copy(snackbarEvent = message)
                }
            })
    }

    fun connectToHost(hostIp: String, controlPort: Int, roomCode: String) = connectLocal(hostIp, controlPort, roomCode, null)

    private fun connectLocal(hostIp: String, controlPort: Int, roomCode: String, expectedRoot: String?, explicitNetwork: Network? = null, keepWifi: Boolean = false, smartOptIn: Boolean = false) {
        val cleanIp = hostIp.trim()
        val cleanCode = roomCode.trim().uppercase()
        val octets = cleanIp.split('.')
        val localAddress = octets.size == 4 && octets.all { it.toIntOrNull()?.let { n -> n in 0..255 } == true } &&
            (octets[0] == "10" || (octets[0] == "192" && octets[1] == "168") ||
                (octets[0] == "172" && (octets[1].toIntOrNull() ?: -1) in 16..31) ||
                (octets[0] == "169" && octets[1] == "254"))
        if (!localAddress || controlPort !in 1..65535 || cleanCode.isBlank()) {
            _uiState.update { it.copy(snackbarEvent = "Masukkan IPv4 privat Host, port, dan kode ruangan lokal.") }
            return
        }

        val boundNetwork = explicitNetwork ?: localNetworkFor(cleanIp)
        if (expectedRoot != null && boundNetwork == null) return
        resetConnections(expectedRoot != null, keepWifi || expectedRoot != null)
        val epoch = transportEpoch
        val requestedRoom = LocalRoom(cleanIp, controlPort, cleanCode)
        if (expectedRoot == null) {
            lastLocal = requestedRoom
            updateSettings { it.copy(lastHostIp = cleanIp, lastRoomCode = "") }
        }
        var verifiedForJoin: String? = null
        val client = WalkieClient(
            peerId = peerId,
            localNetwork = boundNetwork,
            expectedRootId = expectedRoot,
            callbacks = object : WalkieClient.Callbacks {
                override fun onTrustedRootVerified(rootId: String) {
                    if (epoch == transportEpoch) verifiedForJoin = rootId
                }
                override fun onConnected(hostIp: String, roomName: String) {
                    if (epoch != transportEpoch) return
                    val verified = verifiedForJoin
                    if (verified != null) {
                        trustedRoom = TrustedLocalSession(verified, requestedRoom)
                        lastLocal = requestedRoom
                        _uiState.update { it.copy(trustedAuto = it.trustedAuto.copy(verified = true,
                            status = if (it.trustedAuto.enabled) "Otomatis aktif · ruang terverifikasi tersambung" else "Ruang terverifikasi · Connect & Forget tersedia")) }
                    } else {
                        trustedRoom = null
                        _uiState.update { it.copy(trustedAuto = TrustedAutoStatus(status = "Host lama: koneksi manual tersedia, otomatis aman memerlukan Alpha04")) }
                    }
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
                    if (smartOptIn && verified != null) viewModelScope.launch {
                        if (epoch == transportEpoch) setTrustedAuto(true)
                    }
                    lastTransportSwitch = android.os.SystemClock.elapsedRealtime()
                    reportHybridStatus("Lokal terhubung")
                    vibrate(35L)
                }

                override fun onConnecting(message: String) {
                    if (epoch != transportEpoch) return
                    verifiedForJoin = null
                    _uiState.update {
                        it.copy(
                            connectionRole = ConnectionRole.CLIENT,
                            connectionState = ConnectionState.CONNECTING,
                            connectionMessage = message,
                        )
                    }
                }

                override fun onDisconnected(reason: String, hostShutdown: Boolean) {
                    if (epoch != transportEpoch) return
                    viewModelScope.launch {
                        if (epoch == transportEpoch && (_uiState.value.voiceRelay.active || _uiState.value.voiceRelay.starting)) {
                            stopVoiceRelayInternal("Relay dihentikan: Host upstream terputus.")
                        }
                        if (epoch == transportEpoch && hostShutdown && _uiState.value.trustedAuto.enabled) {
                            disableTrustedAuto("Host berhenti atau identitas berubah. Gabung manual kembali.", forget = true)
                        }
                    }
                    pttHeld = false
                    stopTransmitImmediate()
                    audioEngine.resetPlayback()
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
                    if (!_uiState.value.trustedAuto.enabled) maybeFallback(hostShutdown)
                }

                override fun onLatencyUpdated(latencyMs: Int) {
                    if (epoch != transportEpoch) return
                    val bars = when {
                        latencyMs <= 30 -> 4
                        latencyMs <= 80 -> 3
                        latencyMs <= 160 -> 2
                        else -> 1
                    }
                    _uiState.update { it.copy(latencyMs = latencyMs, signalBars = bars) }
                }

                override fun onRosterUpdated(members: List<PeerMember>) {
                    if (epoch != transportEpoch) return
                    _uiState.update { it.copy(members = members) }
                }

                override fun onPttGranted(channel: Int) {
                    if (epoch != transportEpoch) return
                    if (pttHeld && channel == _uiState.value.currentChannel) {
                        beginAudioTransmit(isHost = false)
                    } else {
                        walkieClient?.releasePtt(channel)
                    }
                }

                override fun onPttBusy(channel: Int, speakerCallSign: String) {
                    if (epoch != transportEpoch) return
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
                    if (epoch != transportEpoch) return
                    if (channel != _uiState.value.currentChannel) return
                    if (speakerId == null || speakerId == peerId) audioEngine.resetPlayback()
                    if (speakerId == null && pttHeld && _uiState.value.radioState == RadioTxState.TX) {
                        pttHeld = false; stopTransmitImmediate()
                    }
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

                override fun onAudioReceived(channel: Int, encodedAudio: ByteArray, seq: Int, senderHash: Int) {
                    if (epoch != transportEpoch) return
                    if (channel != _uiState.value.currentChannel) return
                    audioEngine.playEncodedFrame(encodedAudio, seq, senderHash) { bars ->
                        _uiState.update { it.copy(waveform = bars) }
                    }
                }

                override fun onCallAlertReceived(channel: Int, fromCallSign: String) {
                    if (epoch != transportEpoch) return
                    if (channel == _uiState.value.currentChannel) {
                        triggerIncomingCallAlert(fromCallSign, isSim = false)
                    }
                }

                override fun onChatReceived(message: LocalChatMessage) {
                    if (epoch != transportEpoch) return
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
            enableAutoReconnect = expectedRoot == null && _uiState.value.settings.autoReconnect,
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

    fun stopAllConnections() = resetConnections(false)

    private fun resetConnections(keepTrustedAuto: Boolean, keepWifi: Boolean = keepTrustedAuto) {
        transportEpoch++
        if (!keepWifi) smartWifi.close()
        if (!keepTrustedAuto) { smartJoinJob?.cancel(); smartJoinJob = null }
        if (!keepTrustedAuto) disableTrustedAuto("Otomatis nonaktif", forget = true)
        stopVoiceRelayInternal()
        preferLocalJob?.cancel()
        preferLocalJob = null
        if (directInUse) { directInUse = false; wifiDirectLink.disconnect() }
        pttHeld = false
        pendingPttTimeout?.cancel()
        fallbackJob?.cancel()
        fallbackJob = null
        onlineClient?.dispose()
        onlineClient = null
        txLimitJob?.cancel()
        stopTransmitImmediate()
        audioEngine.resetPlayback()
        audioEngine.selectCodec(AudioCodecMode.ADPCM_V1)
        clearLocation()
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
                codecLabel = audioEngine.currentCodecLabel(),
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
                isScanningLan = false,
                discoveredHosts = emptyList(),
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

            ConnectionRole.CLIENT, ConnectionRole.ONLINE -> {
                if (state.connectionState != ConnectionState.CONNECTED) {
                    pttHeld = false
                    _uiState.update { it.copy(snackbarEvent = "Belum terhubung ke Host. Buka tab KONEKSI.") }
                    return
                }
                _uiState.update { it.copy(radioState = RadioTxState.TX_REQUESTING) }
                if (state.connectionRole == ConnectionRole.ONLINE) onlineClient?.requestPtt(state.currentChannel)
                else walkieClient?.requestPtt(state.currentChannel)
                pendingPttTimeout?.cancel()
                pendingPttTimeout = viewModelScope.launch {
                    delay(2500L)
                    if (_uiState.value.radioState == RadioTxState.TX_REQUESTING) releasePtt()
                }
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
        if (!pttHeld) return
        pendingPttTimeout?.cancel()
        audioEngine.resetPlayback()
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
        txLimitJob?.cancel()
        txLimitJob = viewModelScope.launch { delay(60000L); if (pttHeld) releasePtt() }
        audioEngine.startTransmit(
            onEncodedFrame = { encoded ->
                if (!isSimOnly) {
                    if (isHost) {
                        hostServer?.sendHostAudio(ch, encoded)
                    } else if (_uiState.value.connectionRole == ConnectionRole.ONLINE) {
                        onlineClient?.sendAudioFrame(ch, encoded)
                    } else {
                        walkieClient?.sendAudioFrame(ch, encoded)
                    }
                }
            },
            onWaveform = { bars ->
                _uiState.update { it.copy(waveform = bars) }
            },
            onError = { err ->
                viewModelScope.launch { releasePtt() }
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
        pendingPttTimeout?.cancel()
        txLimitJob?.cancel()
        stopTransmitImmediate()

        val state = _uiState.value
        val ch = state.currentChannel
        when (state.connectionRole) {
            ConnectionRole.HOST -> hostServer?.releaseHostPtt(ch)
            ConnectionRole.CLIENT -> walkieClient?.releasePtt(ch)
            ConnectionRole.ONLINE -> onlineClient?.releasePtt(ch)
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
            ConnectionRole.ONLINE -> {
                onlineClient?.sendCallAlert(state.currentChannel)
                _uiState.update { it.copy(snackbarEvent = "Sinyal CALL online dikirim ke CH ${state.currentChannel}") }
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
            ConnectionRole.ONLINE -> onlineClient?.sendChat(state.currentChannel, clean)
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

    fun onAppResumed() { appVisible = true }

    fun onAppPaused() {
        appVisible = false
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

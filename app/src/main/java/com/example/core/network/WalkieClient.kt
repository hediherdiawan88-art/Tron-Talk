package com.example.core.network

import android.net.Network
import com.example.core.crypto.RoomCrypto
import com.example.domain.HotspotInfo
import com.example.core.location.ApproximatePoint
import com.example.core.location.LocationWire
import com.example.core.location.LocationUpdate
import com.example.domain.LocalChatMessage
import com.example.domain.PeerMember
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.spec.SecretKeySpec

/**
 * Local offline walkie-talkie Client:
 * - Connects over TCP to Host IP + port
 * - Performs HMAC-SHA256 room-code challenge-response auth
 * - Sends/receives AES-GCM encrypted UDP audio frames
 * - Supports automatic reconnect & instant disconnect notifications
 */
class WalkieClient(
    private val peerId: String,
    private val callbacks: Callbacks,
    private val localNetwork: Network? = null,
    private val expectedRootId: String? = null,
) {
    interface Callbacks {
        fun onConnected(hostIp: String, roomName: String)
        fun onTrustedRootVerified(rootId: String) {}
        fun onConnecting(message: String)
        fun onDisconnected(reason: String, hostShutdown: Boolean)
        fun onLatencyUpdated(latencyMs: Int)
        fun onRosterUpdated(members: List<PeerMember>)
        fun onPttGranted(channel: Int)
        fun onPttBusy(channel: Int, speakerCallSign: String)
        fun onFloorChanged(channel: Int, speakerId: String?, speakerCallSign: String?)
        fun onAudioReceived(channel: Int, encodedAudio: ByteArray, seq: Int, senderHash: Int)
        fun onCallAlertReceived(channel: Int, fromCallSign: String)
        fun onChatReceived(message: LocalChatMessage)
        fun onMemberLocation(update: LocationUpdate) {}
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var connectionJob: Job? = null
    private var udpJob: Job? = null
    private var heartbeatJob: Job? = null

    private var socket: Socket? = null
    private var output: DataOutputStream? = null
    private var udpSocket: DatagramSocket? = null
    private var hostAddress: InetAddress? = null
    private var hostAudioPort: Int = HotspotInfo.DEFAULT_AUDIO_PORT
    private var roomKey: SecretKeySpec? = null
    private var pinnedRootId: String? = expectedRootId
    private val audioSeq = AtomicInteger(0)

    @Volatile
    private var manualDisconnect = false

    @Volatile
    private var autoReconnect = true

    @Volatile
    private var currentCallSign = "UNIT-01"

    @Volatile
    private var currentChannel = 1

    fun connect(
        hostIp: String,
        controlPort: Int,
        roomCode: String,
        callSign: String,
        channel: Int,
        enableAutoReconnect: Boolean,
    ) {
        disconnect(notify = false)
        manualDisconnect = false
        autoReconnect = enableAutoReconnect
        currentCallSign = callSign
        currentChannel = channel
        roomKey = RoomCrypto.deriveKey(roomCode)
        pinnedRootId = expectedRootId

        connectionJob = scope.launch {
            var attempt = 0
            while (isActive && !manualDisconnect) {
                attempt++
                callbacks.onConnecting(
                    if (attempt == 1) "Menghubungkan ke $hostIp..." else "Menghubungkan ulang (#$attempt) ke $hostIp...",
                )
                val hostShutdown = runSingleSession(hostIp, controlPort, roomCode)
                if (manualDisconnect || hostShutdown) {
                    if (hostShutdown && !manualDisconnect) {
                        callbacks.onDisconnected("Host menghentikan ruangan.", hostShutdown = true)
                    }
                    break
                }
                if (!autoReconnect) {
                    callbacks.onDisconnected("Koneksi ke Host terputus.", hostShutdown = false)
                    break
                }
                callbacks.onDisconnected("Koneksi Host terputus. Mencoba hubungkan ulang...", hostShutdown = false)
                delay((attempt.coerceAtMost(4) * 1200L))
            }
        }
    }

    fun setAutoReconnectEnabled(enabled: Boolean) { autoReconnect = enabled }

    private fun rejectRoot(reason: String): Boolean {
        manualDisconnect = true
        callbacks.onDisconnected(reason, hostShutdown = true)
        return true
    }

    private fun runSingleSession(hostIp: String, controlPort: Int, roomCode: String): Boolean {
        var hostRequestedShutdown = false
        try {
            val s = localNetwork?.socketFactory?.createSocket() ?: Socket()
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(hostIp, controlPort), 5000)
            s.soTimeout = 15000
            socket = s
            hostAddress = s.inetAddress

            val input = DataInputStream(s.getInputStream())
            val out = DataOutputStream(s.getOutputStream())
            output = out

            val localUdp = DatagramSocket().apply { soTimeout = 1000; localNetwork?.bindSocket(this) }
            udpSocket = localUdp

            val challenge = Protocol.readJsonFrame(input) ?: return false
            if (challenge.optString("type") != "CHALLENGE") return false
            val nonce = challenge.optString("nonce")
            val rootId = challenge.optString("rootSessionId")
            val rootProof = challenge.optString("rootProof")
            val extensionPresent = rootId.isNotBlank() || rootProof.isNotBlank()
            val rootVerified = extensionPresent && RoomCrypto.verifyHostProof(roomCode, rootId, nonce, rootProof)
            if ((extensionPresent && !rootVerified) || (pinnedRootId != null && (!rootVerified || rootId != pinnedRootId))) {
                return rejectRoot("Identitas Host tidak cocok. Sambungkan ulang secara manual.")
            }
            val clientNonce = RoomCrypto.generateNonceHex()
            val roomName = challenge.optString("roomName", "HOST")
            hostAudioPort = challenge.optInt("audioPort", HotspotInfo.DEFAULT_AUDIO_PORT)
            if (hostAudioPort !in 1..65535) return false
            localUdp.connect(s.inetAddress, hostAudioPort)

            val proof = RoomCrypto.computeAuthProof(roomCode, nonce, peerId)
            Protocol.writeJsonFrame(
                out,
                JSONObject()
                    .put("type", "JOIN")
                    .put("peerId", peerId)
                    .put("clientNonce", clientNonce)
                    .put("callSign", currentCallSign)
                    .put("channel", currentChannel)
                    .put("udpPort", localUdp.localPort)
                    .put("proof", proof),
            )

            val resp = Protocol.readJsonFrame(input) ?: return false
            when (resp.optString("type")) {
                "JOIN_REJECTED" -> {
                    manualDisconnect = true
                    callbacks.onDisconnected(resp.optString("reason", "Kode ruangan salah"), hostShutdown = true)
                    return true
                }
                "JOIN_OK" -> {
                    if (rootVerified) {
                        if (resp.optString("rootSessionId") != rootId ||
                            !RoomCrypto.verifyHostProof(roomCode, rootId, nonce, resp.optString("rootProof"), clientNonce, peerId)) {
                            return rejectRoot("Bukti Host tidak valid. Sambungkan ulang secara manual.")
                        }
                        pinnedRootId = rootId
                        callbacks.onTrustedRootVerified(rootId)
                    }
                    callbacks.onConnected(hostIp, roomName)
                }
                else -> return false
            }

            // Start UDP audio listener & TCP heartbeat
            udpJob?.cancel()
            udpJob = scope.launch { runUdpReceiveLoop(localUdp) }
            heartbeatJob?.cancel()
            heartbeatJob = scope.launch { runHeartbeatLoop(out) }

            while (!manualDisconnect && !s.isClosed) {
                val msg = Protocol.readJsonFrame(input) ?: break
                when (msg.optString("type")) {
                    "PONG" -> {
                        val sent = msg.optLong("ts")
                        val rtt = (System.currentTimeMillis() - sent).toInt().coerceAtLeast(1)
                        callbacks.onLatencyUpdated(rtt)
                    }

                    "ROSTER" -> {
                        val arr = msg.optJSONArray("members")
                        val list = mutableListOf<PeerMember>()
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val obj = arr.getJSONObject(i)
                                val id = obj.optString("id")
                                list.add(
                                    PeerMember(
                                        id = id,
                                        callSign = obj.optString("callSign"),
                                        channel = obj.optInt("channel", 1),
                                        isHost = obj.optBoolean("isHost", false),
                                        isSelf = id == peerId,
                                        isTalking = obj.optBoolean("isTalking", false),
                                        rssiBars = 4,
                                        latencyMs = if (id == peerId) 0 else 10,
                                    ),
                                )
                            }
                        }
                        callbacks.onRosterUpdated(list)
                    }

                    "PTT_GRANT" -> callbacks.onPttGranted(msg.optInt("channel", currentChannel))
                    "PTT_BUSY" -> callbacks.onPttBusy(
                        msg.optInt("channel", currentChannel),
                        msg.optString("callSign", "UNIT"),
                    )

                    "FLOOR_STATE" -> {
                        val ch = msg.optInt("channel", currentChannel)
                        val speakerId = msg.optString("speakerId").ifBlank { null }
                        val callSign = msg.optString("callSign").ifBlank { null }
                        callbacks.onFloorChanged(ch, speakerId, callSign)
                    }

                    "CALL_ALERT" -> {
                        callbacks.onCallAlertReceived(
                            msg.optInt("channel", currentChannel),
                            msg.optString("callSign", "UNIT"),
                        )
                    }

                    LocationWire.KIND -> {
                        val ch = msg.optInt("channel", 0)
                        if (ch == currentChannel) roomKey?.let { secret ->
                            LocationWire.decrypt(secret, msg.optString("senderId"), msg.optString("callSign", "UNIT"), ch,
                                msg.optString("ciphertext"))?.let(callbacks::onMemberLocation)
                        }
                    }

                    "CHAT_MSG" -> {
                        callbacks.onChatReceived(
                            LocalChatMessage(
                                id = msg.optString("id").ifBlank { UUID.randomUUID().toString() },
                                senderId = msg.optString("senderId"),
                                senderCallSign = msg.optString("callSign", "UNIT"),
                                channel = msg.optInt("channel", currentChannel),
                                text = msg.optString("text"),
                                timestampMs = msg.optLong("ts", System.currentTimeMillis()),
                                isSelf = false,
                            ),
                        )
                    }

                    "HOST_SHUTDOWN" -> {
                        hostRequestedShutdown = true
                        break
                    }
                }
            }
        } catch (_: Exception) {
            // handled by retry loop
        } finally {
            cleanupSocketsOnly()
        }
        return hostRequestedShutdown
    }

    private fun runUdpReceiveLoop(localUdp: DatagramSocket) {
        val buf = ByteArray(2048)
        val key = roomKey ?: return
        while (!manualDisconnect && !localUdp.isClosed) {
            try {
                val pkt = DatagramPacket(buf, buf.size)
                localUdp.receive(pkt)
                val header = Protocol.decodeAudioPacket(pkt.data, pkt.length) ?: continue
                if (header.channel != currentChannel) continue
                val plain = RoomCrypto.decrypt(header.encryptedPayload, key) ?: continue
                callbacks.onAudioReceived(header.channel, plain, header.seq, header.senderHash)
            } catch (_: SocketTimeoutException) {
                // keep checking
            } catch (_: Exception) {
                break
            }
        }
    }

    private suspend fun runHeartbeatLoop(out: DataOutputStream) {
        while (!manualDisconnect && socket?.isClosed == false) {
            delay(3000L)
            runCatching {
                Protocol.writeJsonFrame(
                    out,
                    JSONObject()
                        .put("type", "PING")
                        .put("ts", System.currentTimeMillis()),
                )
            }
        }
    }

    fun updateProfile(callSign: String, channel: Int) {
        currentCallSign = callSign
        currentChannel = channel
        val out = output ?: return
        scope.launch {
            runCatching {
                Protocol.writeJsonFrame(
                    out,
                    JSONObject()
                        .put("type", "UPDATE_PROFILE")
                        .put("callSign", callSign)
                        .put("channel", channel),
                )
            }
        }
    }

    fun requestPtt(channel: Int) {
        val out = output ?: return
        scope.launch {
            runCatching {
                Protocol.writeJsonFrame(
                    out,
                    JSONObject()
                        .put("type", "PTT_REQUEST")
                        .put("channel", channel),
                )
            }
        }
    }

    fun releasePtt(channel: Int) {
        val out = output ?: return
        scope.launch {
            runCatching {
                Protocol.writeJsonFrame(
                    out,
                    JSONObject()
                        .put("type", "PTT_RELEASE")
                        .put("channel", channel),
                )
            }
        }
    }

    fun sendAudioFrame(channel: Int, encodedFrame: ByteArray) {
        val localUdp = udpSocket ?: return
        val addr = hostAddress ?: return
        val key = roomKey ?: return
        val encrypted = RoomCrypto.encrypt(encodedFrame, key)
        val packet = Protocol.encodeAudioPacket(
            channel = channel,
            seq = audioSeq.incrementAndGet(),
            senderHash = peerId.hashCode(),
            encryptedPayload = encrypted,
        )
        runCatching {
            localUdp.send(DatagramPacket(packet, packet.size, addr, hostAudioPort))
        }
    }

    fun sendCallAlert(channel: Int) {
        val out = output ?: return
        scope.launch {
            runCatching {
                Protocol.writeJsonFrame(
                    out,
                    JSONObject()
                        .put("type", "CALL_ALERT")
                        .put("channel", channel),
                )
            }
        }
    }

    fun sendLocation(channel: Int, point: ApproximatePoint?, timestampMs: Long) {
        if (channel != currentChannel) return
        val out = output ?: return
        val secret = roomKey ?: return
        val ciphertext = LocationWire.encrypt(secret, peerId, channel, point, timestampMs) ?: return
        scope.launch { runCatching { Protocol.writeJsonFrame(out,
            JSONObject().put("type", LocationWire.KIND).put("channel", channel).put("ciphertext", ciphertext)) } }
    }

    fun sendChat(channel: Int, text: String) {
        val out = output ?: return
        val id = UUID.randomUUID().toString()
        val msg = LocalChatMessage(
            id = id,
            senderId = peerId,
            senderCallSign = currentCallSign,
            channel = channel,
            text = text,
            isSelf = true,
        )
        callbacks.onChatReceived(msg)
        scope.launch {
            runCatching {
                Protocol.writeJsonFrame(
                    out,
                    JSONObject()
                        .put("type", "CHAT_MSG")
                        .put("id", id)
                        .put("channel", channel)
                        .put("text", text),
                )
            }
        }
    }

    fun disconnect(notify: Boolean = true) {
        manualDisconnect = true
        connectionJob?.cancel()
        connectionJob = null
        cleanupSocketsOnly()
        if (notify) {
            callbacks.onDisconnected("Terputus dari Host.", hostShutdown = false)
        }
    }

    private fun cleanupSocketsOnly() {
        heartbeatJob?.cancel()
        heartbeatJob = null
        udpJob?.cancel()
        udpJob = null
        runCatching { socket?.close() }
        socket = null
        output = null
        runCatching { udpSocket?.close() }
        udpSocket = null
    }
}

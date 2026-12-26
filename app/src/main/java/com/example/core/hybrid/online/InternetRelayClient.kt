package com.example.core.hybrid.online

import com.example.core.crypto.RoomCrypto
import com.example.core.network.Protocol
import com.example.core.network.WalkieClient
import com.example.core.location.ApproximatePoint
import com.example.core.location.LocationWire
import com.example.domain.LocalChatMessage
import com.example.domain.PeerMember
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.net.URI
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.spec.SecretKeySpec

/**
 * Opt-in private Internet room. TLS/WSS only; the user supplies the endpoint and invite.
 * No default service, no room-code reuse, no audio recording or credential logging.
 */
class InternetRelayClient(private val peerId: String, private val callbacks: WalkieClient.Callbacks) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(5, TimeUnit.SECONDS)
        .pingInterval(10, TimeUnit.SECONDS)
        .build()
    private val generation = AtomicInteger()
    private val seq = AtomicInteger()
    @Volatile private var socket: WebSocket? = null
    @Volatile private var joined = false
    @Volatile private var wanted = false
    @Volatile private var grantedChannel = 0
    @Volatile private var requestedChannel = 0
    @Volatile private var currentChannel = 1
    @Volatile private var currentCallSign = "UNIT"
    @Volatile private var currentSpeakerId: String? = null
    @Volatile private var key: SecretKeySpec? = null
    @Volatile private var heartbeat: Job? = null
    @Volatile private var retry: Job? = null
    private var lastReceivedSeq = -1
    private var lastReceivedSender: String? = null

    /**
     * Room codec is pinned for the session. Use ADPCM by default until Opus is selected
     * consistently in the audio engine for every participant. Mismatches reject the join.
     */
    fun connect(endpoint: String, roomId: String, inviteToken: String, callSign: String,
                channel: Int, enableAutoReconnect: Boolean, codec: String = "adpcm") {
        disconnect(notify = false)
        if (!validSettings(endpoint, roomId, inviteToken) || channel !in 1..16 ||
            codec !in listOf("adpcm", "opus") || !Regex("[A-Za-z0-9_-]{1,80}").matches(peerId)) {
            callbacks.onDisconnected("Endpoint WSS / undangan ruangan tidak valid.", true)
            return
        }
        currentChannel = channel
        currentCallSign = callSign
        wanted = true
        key = RoomCrypto.deriveKey(inviteToken, "trontalk-relay-v1:$roomId")
        seq.set(0)
        val g = generation.incrementAndGet()
        val request = Request.Builder().url(endpoint)
            .header("Authorization", "Bearer $inviteToken")
            .header("X-Tron-Room", roomId).build()
        dial(request, g, codec, enableAutoReconnect, 0)
    }

    @Synchronized private fun active(g: Int, ws: WebSocket): Boolean = wanted && generation.get() == g && socket === ws

    @Synchronized private fun dial(request: Request, g: Int, codec: String, autoReconnect: Boolean, attempt: Int) {
        if (!wanted || generation.get() != g) return
        callbacks.onConnecting("Menghubungkan ke relay Internet…")
        val listener = object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                if (!active(g, ws)) { ws.cancel(); return }
                val join = JSONObject().put("type", "JOIN")
                    .put("peerId", peerId).put("callSign", currentCallSign)
                    .put("channel", currentChannel).put("codec", codec)
                if (!ws.send(join.toString())) ws.cancel()
            }
            override fun onMessage(ws: WebSocket, text: String) {
                if (!active(g, ws) || text.length > 32768) return
                val m = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (m.optString("type")) {
                    "JOIN_OK" -> {
                        if (m.optString("codec", "adpcm") != codec) { ws.close(1008, "Codec mismatch"); return }
                        joined = true; grantedChannel = 0; requestedChannel = 0; currentSpeakerId = null
                        lastReceivedSeq = -1; lastReceivedSender = null
                        callbacks.onConnected(request.url.host, m.optString("roomName", "INTERNET"))
                        heartbeat?.cancel()
                        heartbeat = scope.launch {
                            while (isActive && active(g, ws) && joined) {
                                delay(3000L)
                                send(JSONObject().put("type", "PING").put("ts", System.currentTimeMillis()))
                            }
                        }
                    }
                    "PONG" -> if (joined) callbacks.onLatencyUpdated((System.currentTimeMillis() - m.optLong("ts")).coerceIn(1, 60000).toInt())
                    "ROSTER" -> if (joined) {
                        val a = m.optJSONArray("members") ?: return
                        val members = (0 until minOf(a.length(), 128)).mapNotNull { i ->
                            val o = a.optJSONObject(i) ?: return@mapNotNull null
                            val id = o.optString("id")
                            PeerMember(id = id, callSign = o.optString("callSign"), channel = o.optInt("channel", 1),
                                isHost = false, isSelf = id == peerId, isTalking = o.optBoolean("isTalking"),
                                rssiBars = 0, latencyMs = 0)
                        }
                        callbacks.onRosterUpdated(members)
                    }
                    "PTT_GRANT" -> if (joined && m.optInt("channel") == currentChannel) {
                        if (requestedChannel == currentChannel) {
                            grantedChannel = currentChannel
                            callbacks.onPttGranted(currentChannel)
                        } else releasePtt(currentChannel)
                    }
                    "PTT_BUSY" -> if (joined && m.optInt("channel") == currentChannel) {
                        grantedChannel = 0; requestedChannel = 0
                        callbacks.onPttBusy(currentChannel, m.optString("callSign", "UNIT"))
                    }
                    "FLOOR_STATE" -> if (joined && m.optInt("channel") == currentChannel) {
                        val speaker = m.optString("speakerId").ifBlank { null }
                        currentSpeakerId = speaker
                        if (speaker != peerId && grantedChannel != 0) { grantedChannel = 0; requestedChannel = 0 }
                        if (speaker != lastReceivedSender) {
                            lastReceivedSender = speaker
                            lastReceivedSeq = -1
                        }
                        callbacks.onFloorChanged(currentChannel, speaker, m.optString("callSign").ifBlank { null })
                    }
                    "CALL_ALERT" -> if (joined && m.optInt("channel") == currentChannel)
                        callbacks.onCallAlertReceived(currentChannel, m.optString("callSign", "UNIT"))
                    LocationWire.KIND -> if (joined && m.optInt("channel") == currentChannel) {
                        key?.let { LocationWire.decrypt(it, m.optString("senderId"), m.optString("callSign", "UNIT"), currentChannel,
                            m.optString("ciphertext"))?.let(callbacks::onMemberLocation) }
                    }
                    "CHAT_MSG" -> if (joined && m.optInt("channel") == currentChannel)
                        callbacks.onChatReceived(LocalChatMessage(
                            id = m.optString("id"), senderId = m.optString("senderId"),
                            senderCallSign = m.optString("callSign", "UNIT"), channel = currentChannel,
                            text = m.optString("text").take(256), timestampMs = m.optLong("ts", System.currentTimeMillis()),
                            isSelf = m.optString("senderId") == peerId))
                }
            }
            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                if (!active(g, ws) || !joined || bytes.size !in 41..2048) return
                val payload = bytes.toByteArray()
                val header = Protocol.decodeAudioPacket(payload, payload.size) ?: return
                val speaker = currentSpeakerId ?: return
                if (speaker == peerId || header.channel != currentChannel || header.senderHash != speaker.hashCode() ||
                    header.seq <= lastReceivedSeq) return
                val secret = key ?: return
                val decoded = RoomCrypto.decrypt(header.encryptedPayload, secret, payload.copyOfRange(0, 12)) ?: return
                if (decoded.isEmpty() || decoded.size > 1900) return
                lastReceivedSeq = header.seq
                callbacks.onAudioReceived(header.channel, decoded, header.seq, header.senderHash)
            }
            override fun onClosing(ws: WebSocket, code: Int, reason: String) { ws.close(code, null) }
            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                lost(ws, request, g, codec, autoReconnect && code != 1008, attempt, code == 1008)
            }
            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                val rejected = response?.code in listOf(401, 403, 404)
                response?.close()
                lost(ws, request, g, codec, autoReconnect && !rejected, attempt, rejected)
            }
        }
        socket = http.newWebSocket(request, listener)
    }

    @Synchronized private fun lost(ws: WebSocket, request: Request, g: Int, codec: String,
                      autoReconnect: Boolean, attempt: Int, rejected: Boolean) {
        if (!active(g, ws)) return
        socket = null; joined = false; grantedChannel = 0; requestedChannel = 0; currentSpeakerId = null
        heartbeat?.cancel(); heartbeat = null
        if (!autoReconnect || rejected) {
            wanted = false; key = null
            callbacks.onDisconnected(if (rejected) "Undangan, ruangan, atau codec ditolak relay." else "Relay Internet terputus.", rejected)
            return
        }
        callbacks.onDisconnected("Relay Internet terputus. Mencoba hubungkan ulang…", false)
        retry?.cancel()
        retry = scope.launch {
            delay(((attempt + 1).coerceAtMost(5) * 1500L))
            if (wanted && generation.get() == g) dial(request, g, codec, autoReconnect, attempt + 1)
        }
    }

    private fun send(m: JSONObject) {
        val ws = socket ?: return
        if (!joined) return
        if (!ws.send(m.toString())) ws.cancel()
    }
    fun updateProfile(callSign: String, channel: Int) {
        if (channel !in 1..16) return
        grantedChannel = 0; requestedChannel = 0; currentSpeakerId = null; lastReceivedSeq = -1; lastReceivedSender = null
        currentCallSign = callSign; currentChannel = channel
        send(JSONObject().put("type", "UPDATE_PROFILE").put("callSign", callSign).put("channel", channel))
    }
    fun requestPtt(channel: Int) { if (joined && channel == currentChannel) { requestedChannel = channel; send(JSONObject().put("type", "PTT_REQUEST").put("channel", channel)) } }
    fun releasePtt(channel: Int) {
        grantedChannel = 0; requestedChannel = 0
        send(JSONObject().put("type", "PTT_RELEASE").put("channel", channel))
    }
    fun sendAudioFrame(channel: Int, encodedFrame: ByteArray) {
        val ws = socket ?: return
        val secret = key ?: return
        if (!joined || channel != currentChannel || channel != grantedChannel ||
            encodedFrame.isEmpty() || encodedFrame.size > 1900 || ws.queueSize() > 32768) return
        val packetSeq = seq.incrementAndGet()
        if (packetSeq <= 0) { ws.cancel(); return }
        val hash = peerId.hashCode()
        val aad = ByteBuffer.allocate(12).putShort(Protocol.MAGIC_AUDIO).put(Protocol.VERSION)
            .put(channel.toByte()).putInt(packetSeq).putInt(hash).array()
        val encrypted = runCatching { RoomCrypto.encrypt(encodedFrame, secret, aad) }.getOrNull() ?: return
        if (!ws.send(Protocol.encodeAudioPacket(channel, packetSeq, hash, encrypted).toByteString())) ws.cancel()
    }
    fun sendCallAlert(channel: Int) { if (channel == currentChannel) send(JSONObject().put("type", "CALL_ALERT").put("channel", channel)) }
    fun sendLocation(channel: Int, point: ApproximatePoint?, timestampMs: Long) {
        if (!joined || channel != currentChannel) return
        val secret = key ?: return
        val ciphertext = LocationWire.encrypt(secret, peerId, channel, point, timestampMs) ?: return
        send(JSONObject().put("type", LocationWire.KIND).put("channel", channel).put("ciphertext", ciphertext))
    }
    fun sendChat(channel: Int, text: String) {
        if (channel != currentChannel || text.isBlank()) return
        send(JSONObject().put("type", "CHAT_MSG").put("channel", channel).put("id", UUID.randomUUID().toString()).put("text", text.take(256)))
    }

    @Synchronized fun disconnect(notify: Boolean = true) {
        wanted = false; generation.incrementAndGet(); joined = false; grantedChannel = 0; requestedChannel = 0; key = null
        heartbeat?.cancel(); heartbeat = null; retry?.cancel(); retry = null
        val old = socket; socket = null; old?.cancel()
        if (notify) callbacks.onDisconnected("Terputus dari relay Internet.", false)
    }

    fun dispose() {
        disconnect(notify = false)
        scope.cancel()
        http.dispatcher.cancelAll()
        http.connectionPool.evictAll()
    }

    companion object {
        fun validSettings(endpoint: String, roomId: String, inviteToken: String): Boolean = runCatching {
            val uri = URI(endpoint)
            uri.scheme.equals("wss", ignoreCase = true) && !uri.host.isNullOrBlank() &&
                uri.userInfo == null && uri.query == null && uri.fragment == null && uri.path == "/radio" &&
                Regex("[A-Za-z0-9_-]{1,64}").matches(roomId) &&
                Regex("[A-Za-z0-9_-]{43,128}").matches(inviteToken)
        }.getOrDefault(false)
    }
}

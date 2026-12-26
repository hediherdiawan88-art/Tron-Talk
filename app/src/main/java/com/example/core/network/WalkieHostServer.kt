package com.example.core.network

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
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.spec.SecretKeySpec

/**
 * Local offline walkie-talkie Host server:
 * - TCP control server with challenge-response HMAC room-code auth
 * - Strict half-duplex floor arbitration per channel (1 speaker at a time + lease timeout)
 * - UDP audio relay encrypting/decrypting frames with AES-GCM room key
 * - UDP discovery responder for zero-config LAN scans
 */
class WalkieHostServer(
    private val hostPeerId: String,
    private val roomName: String,
    private val roomCode: String,
    private val controlPort: Int = HotspotInfo.DEFAULT_CONTROL_PORT,
    private val audioPort: Int = HotspotInfo.DEFAULT_AUDIO_PORT,
    private val discoveryPort: Int = HotspotInfo.DEFAULT_DISCOVERY_PORT,
    private val callbacks: Callbacks,
    private val bindIp: String? = null,
) {
    interface Callbacks {
        fun onRosterChanged(members: List<PeerMember>)
        fun onFloorChanged(channel: Int, speakerId: String?, speakerCallSign: String?)
        fun onAudioReceived(channel: Int, senderCallSign: String, encodedAudio: ByteArray, seq: Int, senderHash: Int)
        fun onCallAlertReceived(channel: Int, fromCallSign: String)
        fun onChatReceived(message: LocalChatMessage)
        fun onMemberLocation(update: LocationUpdate) {}
        fun onServerError(message: String)
    }

    private data class ClientSession(
        val id: String,
        val senderHash: Int,
        @Volatile var callSign: String,
        @Volatile var channel: Int,
        val socket: Socket,
        val output: DataOutputStream,
        val udpAddress: InetAddress,
        val udpPort: Int,
        @Volatile var lastSeenMs: Long = System.currentTimeMillis(),
        @Volatile var lastLocationTs: Long = 0,
        @Volatile var lastLocationAt: Long = 0,
    )

    private data class FloorLease(
        val speakerId: String,
        val callSign: String,
        @Volatile var expiresAtMs: Long,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val roomKey: SecretKeySpec = RoomCrypto.deriveKey(roomCode)

    private val clients = ConcurrentHashMap<String, ClientSession>()
    private val channelFloors = ConcurrentHashMap<Int, FloorLease>()
    private val floorLock = Any()
    private val clientLock = Any()
    private val audioSeq = AtomicInteger(0)

    private var serverSocket: ServerSocket? = null
    private var audioSocket: DatagramSocket? = null
    private var discoverySocket: DatagramSocket? = null
    @Volatile private var running = false
    private val jobs = mutableListOf<Job>()

    @Volatile
    private var hostCallSign: String = "HOST-01"

    @Volatile
    private var hostChannel: Int = 1

    fun start(initialCallSign: String, initialChannel: Int) {
        if (running) return
        running = true
        hostCallSign = initialCallSign
        hostChannel = initialChannel

        jobs += scope.launch { runTcpControlServer() }
        jobs += scope.launch { runUdpAudioRelay() }
        jobs += scope.launch { runDiscoveryResponder() }
        jobs += scope.launch { runLeaseWatchdog() }
        notifyRoster()
    }

    fun updateHostProfile(callSign: String, channel: Int) {
        val oldChannel = hostChannel
        if (oldChannel != channel) {
            releaseFloorIfOwner(oldChannel, hostPeerId)
        }
        hostCallSign = callSign
        hostChannel = channel
        notifyRoster()
        broadcastRoster()
    }

    fun requestHostPtt(channel: Int): Pair<Boolean, String?> = synchronized(floorLock) {
        val now = System.currentTimeMillis()
        val lease = channelFloors[channel]
        if (lease != null && lease.expiresAtMs > now && lease.speakerId != hostPeerId) {
            return@synchronized false to lease.callSign
        }
        channelFloors[channel] = FloorLease(hostPeerId, hostCallSign, now + FLOOR_LEASE_MS)
        broadcastFloor(channel, hostPeerId, hostCallSign)
        callbacks.onFloorChanged(channel, hostPeerId, hostCallSign)
        return@synchronized true to null
    }

    fun releaseHostPtt(channel: Int) {
        releaseFloorIfOwner(channel, hostPeerId)
    }

    fun sendHostAudio(channel: Int, encodedFrame: ByteArray) {
        val now = System.currentTimeMillis()
        val permitted = synchronized(floorLock) {
            val lease = channelFloors[channel]
            if (lease?.speakerId != hostPeerId || lease.expiresAtMs <= now || channel != hostChannel) false
            else { lease.expiresAtMs = now + FLOOR_LEASE_MS; true }
        }
        if (!permitted) return
        val socket = audioSocket ?: return
        val encrypted = RoomCrypto.encrypt(encodedFrame, roomKey)
        val packetBytes = Protocol.encodeAudioPacket(
            channel = channel,
            seq = audioSeq.incrementAndGet(),
            senderHash = hostPeerId.hashCode(),
            encryptedPayload = encrypted,
        )
        relayPacketToChannel(channel, hostPeerId, packetBytes, socket)
    }

    fun sendHostCallAlert(channel: Int) {
        val msg = JSONObject()
            .put("type", "CALL_ALERT")
            .put("channel", channel)
            .put("callSign", hostCallSign)
        broadcastToChannel(channel, msg)
    }

    fun sendHostLocation(channel: Int, point: ApproximatePoint?, timestampMs: Long) {
        if (!running || channel != hostChannel) return
        val ciphertext = LocationWire.encrypt(roomKey, hostPeerId, channel, point, timestampMs) ?: return
        broadcastToChannel(channel, JSONObject().put("type", LocationWire.KIND).put("senderId", hostPeerId)
            .put("callSign", hostCallSign).put("channel", channel).put("ciphertext", ciphertext))
    }

    fun sendHostChat(channel: Int, text: String) {
        val chat = LocalChatMessage(
            id = UUID.randomUUID().toString(),
            senderId = hostPeerId,
            senderCallSign = hostCallSign,
            channel = channel,
            text = text,
            isSelf = true,
        )
        val msg = JSONObject()
            .put("type", "CHAT_MSG")
            .put("id", chat.id)
            .put("senderId", chat.senderId)
            .put("callSign", chat.senderCallSign)
            .put("channel", chat.channel)
            .put("text", chat.text)
            .put("ts", chat.timestampMs)
        broadcastToChannel(channel, msg)
        callbacks.onChatReceived(chat)
    }

    fun stop() {
        if (!running) return
        running = false
        val bye = JSONObject().put("type", "HOST_SHUTDOWN")
        clients.values.forEach { session ->
            runCatching { Protocol.writeJsonFrame(session.output, bye) }
            runCatching { session.socket.close() }
        }
        clients.clear()
        channelFloors.clear()
        jobs.forEach { it.cancel() }
        jobs.clear()
        runCatching { serverSocket?.close() }
        runCatching { audioSocket?.close() }
        runCatching { discoverySocket?.close() }
        serverSocket = null
        audioSocket = null
        discoverySocket = null
        notifyRoster()
    }

    private suspend fun runTcpControlServer() {
        try {
            val server = ServerSocket().apply { reuseAddress = true; bind(java.net.InetSocketAddress(if (bindIp != null) InetAddress.getByName(bindIp) else null, controlPort)) }
            serverSocket = server
            while (running) {
                val clientSocket = server.accept()
                scope.launch { handleClientSocket(clientSocket) }
            }
        } catch (e: Exception) {
            if (running) {
                callbacks.onServerError("TCP Server berhenti: ${e.message ?: "error"}")
            }
        }
    }

    private val rootSessionId = UUID.randomUUID().toString()

    private fun handleClientSocket(socket: Socket) {
        var session: ClientSession? = null
        try {
            socket.tcpNoDelay = true
            socket.soTimeout = 15000
            val input = DataInputStream(socket.getInputStream())
            val output = DataOutputStream(socket.getOutputStream())

            // Step 1: Challenge-response auth
            val nonce = RoomCrypto.generateNonceHex()
            Protocol.writeJsonFrame(
                output,
                JSONObject()
                    .put("type", "CHALLENGE")
                    .put("nonce", nonce)
                    .put("rootSessionId", rootSessionId)
                    .put("rootProof", RoomCrypto.hostProof(roomCode, rootSessionId, nonce))
                    .put("roomName", roomName)
                    .put("audioPort", audioPort),
            )

            val joinReq = Protocol.readJsonFrame(input) ?: return
            if (joinReq.optString("type") != "JOIN") return
            val peerId = joinReq.optString("peerId")
            if (peerId.isBlank() || peerId.length > 80 || peerId == hostPeerId) return
            val proof = joinReq.optString("proof")
            if (!RoomCrypto.verifyAuthProof(roomCode, nonce, peerId, proof)) {
                Protocol.writeJsonFrame(
                    output,
                    JSONObject()
                        .put("type", "JOIN_REJECTED")
                        .put("reason", "Kode ruangan tidak cocok"),
                )
                return
            }

            val callSign = joinReq.optString("callSign", "UNIT").take(16)
            val channel = joinReq.optInt("channel", 1).coerceIn(1, 16)
            val clientUdpPort = joinReq.optInt("udpPort", 0)
            if (clientUdpPort !in 1..65535) return
            val newSession = ClientSession(
                id = peerId,
                senderHash = peerId.hashCode(),
                callSign = callSign,
                channel = channel,
                socket = socket,
                output = output,
                udpAddress = socket.inetAddress,
                udpPort = clientUdpPort,
            )
            val accepted = synchronized(clientLock) {
                if (clients.size >= 32 || newSession.senderHash == hostPeerId.hashCode() || clients.containsKey(peerId) || clients.values.any {
                    it.senderHash == newSession.senderHash ||
                        (it.udpAddress == newSession.udpAddress && it.udpPort == newSession.udpPort)
                }) false
                else { clients[peerId] = newSession; true }
            }
            if (!accepted) {
                Protocol.writeJsonFrame(output, JSONObject().put("type", "JOIN_REJECTED")
                    .put("reason", "ID atau endpoint sudah digunakan, atau ruang penuh"))
                return
            }
            session = newSession

            Protocol.writeJsonFrame(
                output,
                JSONObject()
                    .put("type", "JOIN_OK")
                    .put("peerId", peerId)
                    .put("roomName", roomName)
                    .put("rootSessionId", rootSessionId)
                    .put("rootProof", RoomCrypto.hostProof(roomCode, rootSessionId, nonce, joinReq.optString("clientNonce"), peerId))
                    .put("audioPort", audioPort),
            )

            notifyRoster()
            broadcastRoster()

            // Send active floor state if someone is currently talking on client's channel
            channelFloors[channel]?.let { lease ->
                if (lease.expiresAtMs > System.currentTimeMillis()) {
                    Protocol.writeJsonFrame(
                        output,
                        JSONObject()
                            .put("type", "FLOOR_STATE")
                            .put("channel", channel)
                            .put("speakerId", lease.speakerId)
                            .put("callSign", lease.callSign),
                    )
                }
            }

            // Step 2: Command loop
            while (running && !socket.isClosed) {
                val msg = Protocol.readJsonFrame(input) ?: break
                newSession.lastSeenMs = System.currentTimeMillis()
                when (msg.optString("type")) {
                    "PING" -> {
                        Protocol.writeJsonFrame(
                            output,
                            JSONObject()
                                .put("type", "PONG")
                                .put("ts", msg.optLong("ts")),
                        )
                    }

                    "UDP_REGISTER" -> {
                        if (msg.optInt("udpPort", newSession.udpPort) != newSession.udpPort) break
                    }

                    "UPDATE_PROFILE" -> {
                        val newCh = msg.optInt("channel", newSession.channel).coerceIn(1, 16)
                        if (newCh != newSession.channel) {
                            releaseFloorIfOwner(newSession.channel, newSession.id)
                        }
                        newSession.callSign = msg.optString("callSign", newSession.callSign).take(16)
                        newSession.channel = newCh
                        notifyRoster()
                        broadcastRoster()
                        val lease = channelFloors[newCh]
                        if (lease != null && lease.expiresAtMs > System.currentTimeMillis()) {
                            Protocol.writeJsonFrame(
                                output,
                                JSONObject()
                                    .put("type", "FLOOR_STATE")
                                    .put("channel", newCh)
                                    .put("speakerId", lease.speakerId)
                                    .put("callSign", lease.callSign),
                            )
                        } else {
                            Protocol.writeJsonFrame(
                                output,
                                JSONObject()
                                    .put("type", "FLOOR_STATE")
                                    .put("channel", newCh)
                                    .put("speakerId", "")
                                    .put("callSign", ""),
                            )
                        }
                    }

                    "PTT_REQUEST" -> synchronized(floorLock) {
                        val ch = msg.optInt("channel", newSession.channel).coerceIn(1, 16)
                        if (ch != newSession.channel) return@synchronized
                        val now = System.currentTimeMillis()
                        val existing = channelFloors[ch]
                        if (existing != null && existing.expiresAtMs > now && existing.speakerId != newSession.id) {
                            Protocol.writeJsonFrame(
                                output,
                                JSONObject()
                                    .put("type", "PTT_BUSY")
                                    .put("channel", ch)
                                    .put("callSign", existing.callSign),
                            )
                        } else {
                            channelFloors[ch] = FloorLease(newSession.id, newSession.callSign, now + FLOOR_LEASE_MS)
                            Protocol.writeJsonFrame(
                                output,
                                JSONObject()
                                    .put("type", "PTT_GRANT")
                                    .put("channel", ch),
                            )
                            broadcastFloor(ch, newSession.id, newSession.callSign)
                            if (ch == hostChannel) {
                                callbacks.onFloorChanged(ch, newSession.id, newSession.callSign)
                            }
                            notifyRoster()
                        }
                    }

                    "PTT_RELEASE" -> {
                        val ch = msg.optInt("channel", newSession.channel).coerceIn(1, 16)
                        releaseFloorIfOwner(ch, newSession.id)
                    }

                    "CALL_ALERT" -> {
                        val ch = msg.optInt("channel", newSession.channel).coerceIn(1, 16)
                        val alert = JSONObject()
                            .put("type", "CALL_ALERT")
                            .put("channel", ch)
                            .put("callSign", newSession.callSign)
                        broadcastToChannel(ch, alert, excludeId = newSession.id)
                        if (ch == hostChannel) {
                            callbacks.onCallAlertReceived(ch, newSession.callSign)
                        }
                    }

                    LocationWire.KIND -> {
                        val ch = msg.optInt("channel", 0)
                        if (ch == newSession.channel) {
                            val ciphertext = msg.optString("ciphertext")
                            val now = System.currentTimeMillis()
                            val update = LocationWire.decrypt(roomKey, newSession.id, newSession.callSign, ch, ciphertext, now)
                            if (update != null && update.sentAt > newSession.lastLocationTs &&
                                (update.point == null || now - newSession.lastLocationAt >= 1000L)) {
                                newSession.lastLocationTs = update.sentAt
                                newSession.lastLocationAt = now
                                broadcastToChannel(ch, JSONObject().put("type", LocationWire.KIND).put("senderId", newSession.id)
                                    .put("callSign", newSession.callSign).put("channel", ch).put("ciphertext", ciphertext), excludeId = newSession.id)
                                if (ch == hostChannel) callbacks.onMemberLocation(update)
                            }
                        }
                    }

                    "CHAT_MSG" -> {
                        val ch = msg.optInt("channel", newSession.channel).coerceIn(1, 16)
                        val text = msg.optString("text").trim().take(160)
                        if (text.isNotEmpty()) {
                            val chat = LocalChatMessage(
                                id = msg.optString("id").ifBlank { UUID.randomUUID().toString() },
                                senderId = newSession.id,
                                senderCallSign = newSession.callSign,
                                channel = ch,
                                text = text,
                                isSelf = false,
                            )
                            val outMsg = JSONObject()
                                .put("type", "CHAT_MSG")
                                .put("id", chat.id)
                                .put("senderId", chat.senderId)
                                .put("callSign", chat.senderCallSign)
                                .put("channel", ch)
                                .put("text", text)
                                .put("ts", chat.timestampMs)
                            broadcastToChannel(ch, outMsg, excludeId = newSession.id)
                            callbacks.onChatReceived(chat)
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // client dropped
        } finally {
            session?.let { s ->
                synchronized(clientLock) { clients.remove(s.id, s) }
                releaseFloorIfOwner(s.channel, s.id)
                runCatching { s.socket.close() }
                notifyRoster()
                broadcastRoster()
            } ?: runCatching { socket.close() }
        }
    }

    private fun runUdpAudioRelay() {
        try {
            val socket = DatagramSocket(null).apply { reuseAddress = true; bind(java.net.InetSocketAddress(if (bindIp != null) InetAddress.getByName(bindIp) else null, audioPort));
                reuseAddress = true
                soTimeout = 1000
            }
            audioSocket = socket
            val buf = ByteArray(2048)
            while (running) {
                try {
                    val pkt = DatagramPacket(buf, buf.size)
                    socket.receive(pkt)
                    val decoded = Protocol.decodeAudioPacket(pkt.data, pkt.length) ?: continue
                    val sender = clients.values.firstOrNull {
                        it.senderHash == decoded.senderHash && it.udpAddress == pkt.address &&
                            it.udpPort == pkt.port && it.channel == decoded.channel
                    } ?: continue
                    val plain = RoomCrypto.decrypt(decoded.encryptedPayload, roomKey) ?: continue
                    val permitted = synchronized(floorLock) {
                        val lease = channelFloors[decoded.channel]
                        val now = System.currentTimeMillis()
                        if (lease == null || lease.speakerId != sender.id || lease.expiresAtMs <= now) false
                        else { lease.expiresAtMs = now + FLOOR_LEASE_MS; true }
                    }
                    if (!permitted) continue
                    sender.lastSeenMs = System.currentTimeMillis()
                    if (decoded.channel == hostChannel) {
                        callbacks.onAudioReceived(decoded.channel, sender.callSign, plain, decoded.seq, decoded.senderHash)
                    }
                    relayPacketToChannel(decoded.channel, sender.id, pkt.data.copyOf(pkt.length), socket)
                } catch (_: SocketTimeoutException) {
                    // loop check
                }
            }
        } catch (e: Exception) {
            if (running) {
                callbacks.onServerError("UDP Relay berhenti: ${e.message ?: "error"}")
            }
        }
    }

    private fun relayPacketToChannel(
        channel: Int,
        excludePeerId: String,
        bytes: ByteArray,
        socket: DatagramSocket,
    ) {
        clients.values.forEach { target ->
            if (target.id != excludePeerId && target.channel == channel) {
                val addr = target.udpAddress
                if (target.udpPort <= 0) return@forEach
                runCatching {
                    socket.send(DatagramPacket(bytes, bytes.size, addr, target.udpPort))
                }
            }
        }
    }

    private fun runDiscoveryResponder() {
        try {
            val socket = DatagramSocket(discoveryPort).apply {
                reuseAddress = true
                broadcast = true
                soTimeout = 1000
            }
            discoverySocket = socket
            val buf = ByteArray(512)
            while (running) {
                try {
                    val pkt = DatagramPacket(buf, buf.size)
                    socket.receive(pkt)
                    val msg = String(pkt.data, 0, pkt.length, Charsets.UTF_8).trim()
                    if (msg == Protocol.DISCOVER_REQUEST) {
                        val memberCount = clients.size + 1
                        val reply = "${Protocol.DISCOVER_REPLY_PREFIX}$roomName|$controlPort|$audioPort|$memberCount"
                        val replyBytes = reply.toByteArray(Charsets.UTF_8)
                        socket.send(DatagramPacket(replyBytes, replyBytes.size, pkt.address, pkt.port))
                    }
                } catch (_: SocketTimeoutException) {
                    // loop check
                }
            }
        } catch (_: Exception) {
            // port may already be bound on restricted env
        }
    }

    private suspend fun runLeaseWatchdog() {
        while (running) {
            delay(400L)
            val now = System.currentTimeMillis()
            synchronized(floorLock) { channelFloors.entries.toList().forEach { (ch, lease) ->
                if (lease.expiresAtMs <= now) {
                    channelFloors.remove(ch, lease)
                    broadcastFloor(ch, null, null)
                    if (ch == hostChannel) {
                        callbacks.onFloorChanged(ch, null, null)
                    }
                    notifyRoster()
                }
            } }
        }
    }

    private fun releaseFloorIfOwner(channel: Int, peerId: String): Unit = synchronized(floorLock) {
        val current = channelFloors[channel] ?: return@synchronized
        if (current.speakerId == peerId) {
            channelFloors.remove(channel)
            broadcastFloor(channel, null, null)
            if (channel == hostChannel) {
                callbacks.onFloorChanged(channel, null, null)
            }
            notifyRoster()
        }
    }

    private fun broadcastFloor(channel: Int, speakerId: String?, callSign: String?) {
        val msg = JSONObject()
            .put("type", "FLOOR_STATE")
            .put("channel", channel)
            .put("speakerId", speakerId.orEmpty())
            .put("callSign", callSign.orEmpty())
        broadcastToChannel(channel, msg)
    }

    private fun broadcastToChannel(channel: Int, msg: JSONObject, excludeId: String? = null) {
        clients.values.forEach { session ->
            if (session.channel == channel && session.id != excludeId) {
                runCatching { Protocol.writeJsonFrame(session.output, msg) }
            }
        }
    }

    private fun broadcastRoster() {
        val array = JSONArray()
        buildRoster().forEach { m ->
            array.put(
                JSONObject()
                    .put("id", m.id)
                    .put("callSign", m.callSign)
                    .put("channel", m.channel)
                    .put("isHost", m.isHost)
                    .put("isTalking", m.isTalking),
            )
        }
        val msg = JSONObject().put("type", "ROSTER").put("members", array)
        clients.values.forEach { session ->
            runCatching { Protocol.writeJsonFrame(session.output, msg) }
        }
    }

    private fun buildRoster(): List<PeerMember> {
        val now = System.currentTimeMillis()
        val hostMember = PeerMember(
            id = hostPeerId,
            callSign = hostCallSign,
            channel = hostChannel,
            isHost = true,
            isSelf = true,
            isTalking = channelFloors[hostChannel]?.let { it.speakerId == hostPeerId && it.expiresAtMs > now } == true,
            rssiBars = 4,
            latencyMs = 0,
        )
        val remoteMembers = clients.values.map { s ->
            PeerMember(
                id = s.id,
                callSign = s.callSign,
                channel = s.channel,
                isHost = false,
                isSelf = false,
                isTalking = channelFloors[s.channel]?.let { it.speakerId == s.id && it.expiresAtMs > now } == true,
                rssiBars = 4,
                latencyMs = 8,
            )
        }
        return listOf(hostMember) + remoteMembers
    }

    private fun notifyRoster() {
        callbacks.onRosterChanged(buildRoster())
    }

    companion object {
        private const val FLOOR_LEASE_MS = 2200L
    }
}

package com.example.core.network

import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A routed, offline voice repeater with one real upstream TCP/UDP session for
 * each downstream radio. It never owns a floor, decrypts audio or changes the
 * user's JOIN proof, peer ID, channel or PTT commands. Root Host remains the
 * single authority. Independent UDP sockets avoid conflating members behind
 * one relay IP. It is not automatic radio mesh and needs two viable IP links.
 */
class VoiceRelayBridge(
    private val relayId: String,
    private val downstreamAddress: InetAddress,
    private val upstreamAddress: InetAddress,
    private val upstreamControlPort: Int,
    private val requestedControlPort: Int,
    private val requestedAudioPort: Int,
    private val makeUpstreamTcp: () -> Socket,
    private val makeUpstreamUdp: () -> DatagramSocket,
    private val listener: (String, Int) -> Unit = { _, _ -> },
) : Closeable {
    companion object {
        const val MAX_HOPS = 4
        const val MAX_CLIENTS = 8
        private const val MAX_AUDIO = 2048
        private const val TIMEOUT_MS = 12000
    }
    private val running = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val slots = Semaphore(MAX_CLIENTS)
    private val sessions = ConcurrentHashMap.newKeySet<Session>()
    private val endpoints = ConcurrentHashMap<InetSocketAddress, Session>()
    private val workers = ThreadPoolExecutor(3 * MAX_CLIENTS + 2, 3 * MAX_CLIENTS + 2, 0L, TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(3 * MAX_CLIENTS))
    @Volatile private var tcpServer: ServerSocket? = null
    @Volatile private var udpServer: DatagramSocket? = null
    val controlPort get() = tcpServer?.localPort ?: requestedControlPort
    val audioPort get() = udpServer?.localPort ?: requestedAudioPort
    @Volatile var hopDepth: Int = 0
        private set

    /** Probe before announcing an AP; a cyclic/unreachable path cannot return a challenge. */
    fun start() {
        check(!closed.get() && running.compareAndSet(false, true))
        try {
            require(upstreamAddress != downstreamAddress && upstreamControlPort in 1..65535)
            makeUpstreamTcp().use { upstream ->
                upstream.connect(InetSocketAddress(upstreamAddress, upstreamControlPort), 4000)
                upstream.soTimeout = 4000
                val challenge = Protocol.readJsonFrame(DataInputStream(upstream.getInputStream()))
                    ?: error("Host upstream tidak menjawab")
                hopDepth = checkedPath(challenge).size + 1
            }
            check(running.get())
            val listenerSocket = ServerSocket()
            tcpServer = listenerSocket
            if (closed.get()) { listenerSocket.close(); error("Relay dihentikan") }
            listenerSocket.reuseAddress = true
            listenerSocket.bind(InetSocketAddress(downstreamAddress, requestedControlPort), MAX_CLIENTS)
            val relaySocket = DatagramSocket(null)
            udpServer = relaySocket
            if (closed.get()) { relaySocket.close(); error("Relay dihentikan") }
            relaySocket.bind(InetSocketAddress(downstreamAddress, requestedAudioPort))
            relaySocket.soTimeout = 1000
            workers.execute(::acceptLoop)
            workers.execute(::udpLoop)
            report("Relay aktif · hop $hopDepth")
        } catch (failure: Exception) {
            close()
            throw failure
        }
    }

    private fun checkedPath(challenge: JSONObject): List<String> {
        require(challenge.optString("type") == "CHALLENGE") { "Upstream bukan radio lokal" }
        val pathJson = challenge.optJSONArray("relayPath")
        val path = if (pathJson != null) List(pathJson.length()) { pathJson.optString(it) } else emptyList()
        require(path.size < MAX_HOPS && path.all { it.isNotBlank() && it.length <= 80 } &&
            path.toSet().size == path.size && relayId !in path) { "Rute relay berulang atau mencapai batas hop" }
        require(challenge.optInt("audioPort", -1) in 1..65535) { "Port audio upstream tidak valid" }
        return path
    }

    private fun report(message: String) {
        if (running.get()) listener(message, sessions.count { it.joined() })
    }

    private fun acceptLoop() {
        try {
            while (running.get()) {
                val client = tcpServer?.accept() ?: break
                if (!running.get() || !slots.tryAcquire()) { client.close(); continue }
                val session = Session(client)
                sessions.add(session)
                if (!running.get()) { session.close(); continue }
                try { workers.execute { session.run() } }
                catch (_: Exception) { session.close() }
            }
        } catch (_: Exception) {
            if (running.get()) { report("Relay TCP berhenti"); close() }
        }
    }

    private fun udpLoop() {
        val socket = udpServer ?: return
        val buf = ByteArray(MAX_AUDIO)
        try {
            while (running.get()) {
                try {
                    val packet = DatagramPacket(buf, buf.size)
                    socket.receive(packet)
                    val endpoint = InetSocketAddress(packet.address, packet.port)
                    endpoints[endpoint]?.forwardUp(packet.data, packet.length)
                } catch (_: SocketTimeoutException) { /* check close */ }
            }
        } catch (_: Exception) {
            if (running.get()) { report("Relay UDP berhenti"); close() }
        }
    }

    private inner class Session(private val downstream: Socket) : Closeable {
        private val done = AtomicBoolean(false)
        @Volatile private var upstream: Socket? = null
        @Volatile private var upUdp: DatagramSocket? = null
        @Volatile private var endpoint: InetSocketAddress? = null
        @Volatile private var authenticated = false
        private val upSeen = PacketWindow()
        private val downSeen = PacketWindow()
        fun joined() = authenticated && !done.get()

        fun run() {
            try {
                downstream.tcpNoDelay = true
                downstream.soTimeout = TIMEOUT_MS
                val downIn = DataInputStream(downstream.getInputStream())
                val downOut = DataOutputStream(downstream.getOutputStream())
                val up = makeUpstreamTcp()
                upstream = up
                if (done.get()) { up.close(); return }
                up.connect(InetSocketAddress(upstreamAddress, upstreamControlPort), 4000)
                up.tcpNoDelay = true
                up.soTimeout = TIMEOUT_MS
                val upIn = DataInputStream(up.getInputStream())
                val upOut = DataOutputStream(up.getOutputStream())
                val challenge = Protocol.readJsonFrame(upIn) ?: return
                val path = checkedPath(challenge)
                val rootAudioPort = challenge.optInt("audioPort")
                val dg = makeUpstreamUdp()
                upUdp = dg
                if (done.get()) { dg.close(); return }
                dg.connect(upstreamAddress, rootAudioPort)
                dg.soTimeout = 1000
                challenge.put("audioPort", audioPort)
                challenge.put("relayPath", JSONArray().apply { (path + relayId).forEach { put(it) } })
                Protocol.writeJsonFrame(downOut, challenge)

                val join = Protocol.readJsonFrame(downIn) ?: return
                require(join.optString("type") == "JOIN" && join.optString("peerId").isNotBlank())
                val clientUdpPort = join.optInt("udpPort", 0)
                require(clientUdpPort in 1..65535)
                val address = InetSocketAddress(downstream.inetAddress, clientUdpPort)
                endpoint = address
                // Reserve endpoint before JOIN to avoid two sessions claiming same UDP socket.
                require(endpoints.putIfAbsent(address, this) == null)
                if (done.get()) { endpoints.remove(address, this); return }
                join.put("udpPort", dg.localPort)
                Protocol.writeJsonFrame(upOut, join)
                val response = Protocol.readJsonFrame(upIn) ?: return
                response.put("audioPort", audioPort)
                Protocol.writeJsonFrame(downOut, response)
                if (response.optString("type") != "JOIN_OK") return
                authenticated = true
                report("Relay aktif · hop $hopDepth")
                workers.execute {
                    try {
                        while (!done.get()) {
                            val msg = Protocol.readJsonFrame(downIn) ?: break
                            // Normal v1 clients register only in JOIN. Fixed mapping avoids
                            // spoofing/rebinding the member's authenticated UDP socket.
                            if (msg.optString("type") == "UDP_REGISTER") {
                                if (msg.optInt("udpPort") != clientUdpPort) break
                                msg.put("udpPort", dg.localPort)
                            }
                            Protocol.writeJsonFrame(upOut, msg)
                        }
                    } catch (_: Exception) { /* disconnect */ }
                    finally { close() }
                }
                workers.execute {
                    val buf = ByteArray(MAX_AUDIO)
                    try {
                        while (!done.get()) {
                            try {
                                val packet = DatagramPacket(buf, buf.size)
                                dg.receive(packet) // connected socket accepts only upstream audio endpoint
                                if (!authenticated || !downSeen.accept(packet.data, packet.length)) continue
                                udpServer?.send(DatagramPacket(packet.data, packet.length, address))
                            } catch (_: SocketTimeoutException) { /* check close */ }
                        }
                    } catch (_: Exception) { /* disconnect */ }
                    finally { close() }
                }
                while (!done.get()) {
                    val msg = Protocol.readJsonFrame(upIn) ?: break
                    Protocol.writeJsonFrame(downOut, msg)
                    if (msg.optString("type") == "HOST_SHUTDOWN") break
                }
            } catch (_: Exception) { /* fail closed */ }
            finally { close() }
        }

        fun forwardUp(bytes: ByteArray, length: Int) {
            if (!authenticated || done.get() || !upSeen.accept(bytes, length)) return
            val socket = upUdp ?: return
            runCatching { socket.send(DatagramPacket(bytes, length, upstreamAddress, socket.port)) }
        }

        override fun close() {
            if (!done.compareAndSet(false, true)) return
            authenticated = false
            endpoint?.let { endpoints.remove(it, this) }
            runCatching { downstream.close() }
            runCatching { upstream?.close() }
            runCatching { upUdp?.close() }
            sessions.remove(this)
            slots.release()
            report("Relay aktif · hop $hopDepth")
        }
    }

    // Small per-direction replay window; no global broadcasts or packet rebroadcast.
    private class PacketWindow {
        private val seen = LinkedHashSet<Long>()
        @Synchronized fun accept(bytes: ByteArray, size: Int): Boolean {
            if (size !in 41..MAX_AUDIO) return false
            val frame = Protocol.decodeAudioPacket(bytes, size) ?: return false
            if (frame.channel !in 1..16) return false
            val key = (frame.senderHash.toLong() shl 32) or (frame.seq.toLong() and 0xffffffffL)
            if (!seen.add(key)) return false
            if (seen.size > 512) seen.remove(seen.first())
            return true
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        running.set(false)
        runCatching { tcpServer?.close() }
        runCatching { udpServer?.close() }
        sessions.toList().forEach { it.close() }
        workers.shutdownNow()
        endpoints.clear()
    }
}

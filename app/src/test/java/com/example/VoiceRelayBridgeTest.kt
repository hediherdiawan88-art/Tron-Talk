package com.example

import com.example.core.crypto.RoomCrypto
import com.example.core.network.Protocol
import com.example.core.network.VoiceRelayBridge
import com.example.core.network.WalkieHostServer
import com.example.domain.LocalChatMessage
import com.example.domain.PeerMember
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.*
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Actual encrypted audio frames and root control frames traverse real TCP/UDP sockets. */
class VoiceRelayBridgeTest {
    private val code = "TEST8X9A"
    private val key = RoomCrypto.deriveKey(code)
    private val rootIp = InetAddress.getByName("127.0.0.1")
    private fun ip(value: Int) = InetAddress.getByName("127.0.0.$value")
    private fun tcpPort() = ServerSocket(0).use { it.localPort }
    private fun udpPort() = DatagramSocket(0).use { it.localPort }
    private val audioReceived = LinkedBlockingQueue<ByteArray>()
    private val errors = LinkedBlockingQueue<String>()

    private fun withRoot(body: (WalkieHostServer, Int) -> Unit) {
        val port = tcpPort()
        val root = WalkieHostServer(
            hostPeerId = "root-A", roomName = "ROOT", roomCode = code,
            controlPort = port, audioPort = udpPort(), discoveryPort = udpPort(), bindIp = rootIp.hostAddress,
            callbacks = object : WalkieHostServer.Callbacks {
                override fun onRosterChanged(members: List<PeerMember>) {}
                override fun onFloorChanged(channel: Int, speakerId: String?, speakerCallSign: String?) {}
                override fun onAudioReceived(channel: Int, senderCallSign: String, encodedAudio: ByteArray, seq: Int, senderHash: Int) { audioReceived.offer(encodedAudio) }
                override fun onCallAlertReceived(channel: Int, fromCallSign: String) {}
                override fun onChatReceived(message: LocalChatMessage) {}
                override fun onServerError(message: String) { errors.offer(message) }
            }
        )
        root.start("HOST-A", 1)
        try {
            var ready = false
            repeat(50) {
                if (!ready) ready = runCatching {
                    Socket().use { socket ->
                        socket.connect(InetSocketAddress(rootIp, port), 150)
                        socket.soTimeout = 500
                        Protocol.readJsonFrame(DataInputStream(socket.getInputStream()))?.optString("type") == "CHALLENGE"
                    }
                }.getOrDefault(false)
                if (!ready) Thread.sleep(30)
            }
            assertTrue("root TCP not ready", ready)
            body(root, port)
            assertTrue(errors.toString(), errors.isEmpty())
        } finally { root.stop() }
    }

    private fun bridge(name: String, down: InetAddress, up: InetAddress, port: Int) =
        VoiceRelayBridge(name, down, up, port, 0, 0, { Socket() }, { DatagramSocket() }).apply { start() }

    private inner class Member(val host: InetAddress, tcpPort: Int, val id: String, roomCode: String = code, channel: Int = 1) : Closeable {
        val tcp = Socket(host, tcpPort)
        val udp = DatagramSocket()
        val input = DataInputStream(tcp.getInputStream())
        val out = DataOutputStream(tcp.getOutputStream())
        val challenge: JSONObject
        val remoteAudioPort: Int
        val joined: Boolean
        init {
            tcp.soTimeout = 3000
            udp.soTimeout = 3000
            challenge = Protocol.readJsonFrame(input)!!
            remoteAudioPort = challenge.optInt("audioPort")
            val clientNonce = RoomCrypto.generateNonceHex()
            send(JSONObject().put("type", "JOIN").put("peerId", id).put("callSign", id)
                .put("clientNonce", clientNonce).put("channel", channel).put("udpPort", udp.localPort)
                .put("proof", RoomCrypto.computeAuthProof(roomCode, challenge.optString("nonce"), id)))
            val response = Protocol.readJsonFrame(input)
            joined = response?.optString("type") == "JOIN_OK"
            if (joined) {
                val rootId = challenge.optString("rootSessionId")
                val nonce = challenge.optString("nonce")
                val confirmed = requireNotNull(response)
                assertEquals(rootId, confirmed.optString("rootSessionId"))
                assertTrue(RoomCrypto.verifyHostProof(roomCode, rootId, nonce, challenge.optString("rootProof")))
                assertTrue(RoomCrypto.verifyHostProof(roomCode, rootId, nonce, confirmed.optString("rootProof"), clientNonce, id))
            }
        }
        fun send(msg: JSONObject) = Protocol.writeJsonFrame(out, msg)
        fun until(type: String): JSONObject {
            repeat(32) {
                val frame = Protocol.readJsonFrame(input) ?: error("Disconnected waiting for $type")
                if (frame.optString("type") == type) return frame
            }
            error("Did not receive $type")
        }
        fun request() { send(JSONObject().put("type", "PTT_REQUEST").put("channel", 1)) }
        fun release() { send(JSONObject().put("type", "PTT_RELEASE").put("channel", 1)) }
        fun bytes(seq: Int, plain: ByteArray, encryptionKey: javax.crypto.spec.SecretKeySpec = key) =
            Protocol.encodeAudioPacket(1, seq, id.hashCode(), RoomCrypto.encrypt(plain, encryptionKey))
        fun sendAudio(packet: ByteArray) { udp.send(DatagramPacket(packet, packet.size, host, remoteAudioPort)) }
        fun receiveAudio(): ByteArray {
            val pkt = DatagramPacket(ByteArray(2048), 2048)
            udp.receive(pkt)
            assertEquals(host, pkt.address)
            assertEquals(remoteAudioPort, pkt.port)
            val parsed = Protocol.decodeAudioPacket(pkt.data, pkt.length)!!
            return RoomCrypto.decrypt(parsed.encryptedPayload, key)!!
        }
        override fun close() { tcp.close(); udp.close() }
    }

    @Test fun directAndRelayShareRootFloorAndEncryptedVoiceInBothDirections() = withRoot { root, port ->
        bridge("relay-B", ip(2), rootIp, port).use { relay ->
            assertEquals(1, relay.hopDepth)
            Member(rootIp, port, "direct-D").use { direct ->
                Member(ip(2), relay.controlPort, "leaf-C").use { leaf ->
                    assertTrue(direct.joined && leaf.joined)
                    assertEquals(direct.challenge.optString("rootSessionId"), leaf.challenge.optString("rootSessionId"))
                    assertEquals(1, leaf.challenge.optJSONArray("relayPath")!!.length())
                    leaf.request()
                    leaf.until("PTT_GRANT")
                    direct.request()
                    assertEquals("leaf-C", direct.until("PTT_BUSY").optString("callSign"))
                    assertFalse(root.requestHostPtt(1).first)

                    val voice = ByteArray(165) { it.toByte() }
                    val encrypted = leaf.bytes(1, voice)
                    leaf.sendAudio(encrypted)
                    leaf.sendAudio(encrypted) // replay must not be forwarded a second time
                    assertArrayEquals(voice, direct.receiveAudio())
                    assertArrayEquals(voice, audioReceived.poll(2, TimeUnit.SECONDS))
                    leaf.sendAudio(leaf.bytes(2, voice, RoomCrypto.deriveKey("WRONG")))
                    DatagramSocket().use { impostor ->
                        val spoof = leaf.bytes(3, voice)
                        impostor.send(DatagramPacket(spoof, spoof.size, ip(2), relay.audioPort))
                    }
                    assertNull("duplicate or invalid audio forwarded", audioReceived.poll(350, TimeUnit.MILLISECONDS))
                    leaf.release()
                    // Read floor transition until release to root, not an earlier grant broadcast.
                    var released = false
                    repeat(8) {
                        if (!released && leaf.until("FLOOR_STATE").optString("speakerId").isBlank()) released = true
                    }
                    assertTrue(released)
                    assertTrue(root.requestHostPtt(1).first)
                    val reply = ByteArray(165) { 7 }
                    root.sendHostAudio(1, reply)
                    assertArrayEquals(reply, leaf.receiveAudio())
                    root.releaseHostPtt(1)
                }
            }
        }
    }

    @Test fun chainedRelaysForwardAudioBothWaysAndRejectBadJoin() = withRoot { root, port ->
        bridge("B", ip(2), rootIp, port).use { first ->
            bridge("C", ip(3), ip(2), first.controlPort).use { second ->
                assertEquals(2, second.hopDepth)
                Member(ip(3), second.controlPort, "wrong", "WRONG").use { assertFalse(it.joined) }
                Member(ip(3), second.controlPort, "end-D").use { end ->
                    assertTrue(end.joined)
                    assertEquals(2, end.challenge.optJSONArray("relayPath")!!.length())
                    val fromRoot = ByteArray(165) { 42 }
                    assertTrue(root.requestHostPtt(1).first)
                    root.sendHostAudio(1, fromRoot)
                    assertArrayEquals(fromRoot, end.receiveAudio())
                    root.releaseHostPtt(1)
                    end.request()
                    end.until("PTT_GRANT")
                    val fromLeaf = ByteArray(165) { 19 }
                    end.sendAudio(end.bytes(1, fromLeaf))
                    assertArrayEquals(fromLeaf, audioReceived.poll(2, TimeUnit.SECONDS))
                    Member(rootIp, port, "end-D").use { duplicate -> assertFalse(duplicate.joined) }
                }
                val duplicateHop = runCatching { bridge("B", ip(4), ip(3), second.controlPort).close() }
                assertTrue("route loop must be rejected", duplicateHop.isFailure)
            }
        }
    }
}

package com.example

import com.example.core.crypto.RoomCrypto
import com.example.core.location.*
import com.example.core.network.Protocol
import com.example.core.network.VoiceRelayBridge
import com.example.core.network.WalkieHostServer
import com.example.domain.LocalChatMessage
import com.example.domain.PeerMember
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.net.*
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class MemberLocationTransportTest {
    private val rootIp=InetAddress.getByName("127.0.0.1")
    private val relayIp=InetAddress.getByName("127.0.0.2")
    private val code="TEST8X9A"
    private val key=RoomCrypto.deriveKey(code)
    private fun tcpPort()=ServerSocket(0).use { it.localPort }
    private fun udpPort()=DatagramSocket(0).use { it.localPort }

    private inner class Member(ip: InetAddress, port: Int, private val id: String, channel: Int): Closeable {
        private val tcp=Socket(ip,port).apply { soTimeout=2000 }
        private val udp=DatagramSocket()
        private val input=DataInputStream(tcp.getInputStream())
        private val out=DataOutputStream(tcp.getOutputStream())
        init {
            val c=Protocol.readJsonFrame(input)!!
            Protocol.writeJsonFrame(out,JSONObject().put("type","JOIN").put("peerId",id).put("callSign",id)
                .put("channel",channel).put("udpPort",udp.localPort)
                .put("proof",RoomCrypto.computeAuthProof(code,c.optString("nonce"),id)))
            assertEquals("JOIN_OK",Protocol.readJsonFrame(input)?.optString("type"))
        }
        fun send(channel: Int, ciphertext: String) {
            Protocol.writeJsonFrame(out,JSONObject().put("type",LocationWire.KIND).put("channel",channel)
                .put("ciphertext",ciphertext).put("senderId","spoof").put("latitude",90))
        }
        fun next(): JSONObject? = try {
            repeat(32) { val frame=Protocol.readJsonFrame(input) ?: return null; if (frame.optString("type")==LocationWire.KIND)return frame }
            null
        } catch (_: SocketTimeoutException) { null }
        override fun close(){tcp.close();udp.close()}
    }
    @Test fun locationThroughRelayUsesAuthenticatedSenderAndChannel(){
        val port=tcpPort()
        val receive=LinkedBlockingQueue<LocationUpdate>()
        val root=WalkieHostServer("ROOT","ROOT",code,controlPort=port,audioPort=udpPort(),discoveryPort=udpPort(),
            bindIp=rootIp.hostAddress,callbacks=object:WalkieHostServer.Callbacks {
                override fun onRosterChanged(members: List<PeerMember>) {}
                override fun onFloorChanged(channel: Int,speakerId: String?,speakerCallSign: String?) {}
                override fun onAudioReceived(channel: Int,senderCallSign: String,encodedAudio: ByteArray,seq: Int,senderHash: Int) {}
                override fun onCallAlertReceived(channel: Int,fromCallSign: String) {}
                override fun onChatReceived(message: LocalChatMessage) {}
                override fun onServerError(message: String) {}
                override fun onMemberLocation(update: LocationUpdate){receive.offer(update)}
            })
        root.start("ROOT",1)
        try {
            var ready=false
            repeat(50) {
                if(!ready)ready=runCatching { Socket().use { s ->
                    s.connect(InetSocketAddress(rootIp,port),150);s.soTimeout=500
                    Protocol.readJsonFrame(DataInputStream(s.getInputStream()))?.optString("type")=="CHALLENGE"
                }}.getOrDefault(false)
                if(!ready)Thread.sleep(25)
            }
            assertTrue(ready)
            VoiceRelayBridge("B",relayIp,rootIp,port,0,0,{Socket()},{DatagramSocket()}).apply { start() }.use { bridge ->
                Member(rootIp,port,"DIRECT",1).use { direct ->
                    Member(rootIp,port,"OTHER",2).use { other ->
                        Member(relayIp,bridge.controlPort,"LEAF",1).use { leaf ->
                            val ts=System.currentTimeMillis()
                            val cipher=LocationWire.encrypt(key,"LEAF",1,ApproximatePoint(-6.5,106.6),ts)!!
                            leaf.send(2,cipher) // wrong channel
                            leaf.send(1,LocationWire.encrypt(key,"SPOOF",1,ApproximatePoint(0.0,0.0),ts)!!) // wrong AAD
                            leaf.send(1,cipher)
                            val frame=direct.next()!!
                            assertEquals("LEAF",frame.optString("senderId"));assertEquals(cipher,frame.optString("ciphertext"))
                            assertFalse(frame.has("latitude"))
                            assertEquals("LEAF",receive.poll(2,TimeUnit.SECONDS)?.senderId)
                            assertNull(other.next())
                            // Hide is authenticated and replaces the marker.
                            leaf.send(1,LocationWire.encrypt(key,"LEAF",1,null,ts+1)!!)
                            val hide=direct.next()!!
                            val update=LocationWire.decrypt(key,"LEAF","LEAF",1,hide.optString("ciphertext"))!!
                            assertNull(update.point)
                        }
                    }
                }
            }
        } finally {root.stop()}
    }
}

package com.example

import com.example.core.audio.ImaAdpcmCodec
import com.example.core.crypto.RoomCrypto
import com.example.core.network.Protocol
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class TronTalkCoreTest {

    @Test
    fun `adpcm codec compresses 4 to 1 and preserves waveform`() {
        val codec = ImaAdpcmCodec()
        val samples = ShortArray(320) { i ->
            (sin(2.0 * PI * 440.0 * i / codec.sampleRate) * 18000.0).toInt().toShort()
        }
        val encoded = codec.encode(samples)
        // 5-byte header + 160 packed bytes = 165 bytes vs 640 raw PCM bytes
        assertEquals(165, encoded.size)
        val decoded = codec.decode(encoded)
        assertEquals(samples.size, decoded.size)
        var maxEnergy = 0
        for (s in decoded) {
            val a = kotlin.math.abs(s.toInt())
            if (a > maxEnergy) maxEnergy = a
        }
        assertTrue("Decoded audio should carry significant signal energy", maxEnergy > 10000)
    }

    @Test
    fun `room crypto hmac auth and aes gcm roundtrip`() {
        val roomCode = RoomCrypto.generateRoomCode()
        assertEquals(6, roomCode.length)
        val nonce = RoomCrypto.generateNonceHex()
        val peerId = "peer-alpha-01"
        val proof = RoomCrypto.computeAuthProof(roomCode, nonce, peerId)
        assertTrue(RoomCrypto.verifyAuthProof(roomCode, nonce, peerId, proof))
        assertFalse(RoomCrypto.verifyAuthProof("WRONG1", nonce, peerId, proof))

        val key = RoomCrypto.deriveKey(roomCode)
        val payload = "TEST-AUDIO-FRAME-123456789".toByteArray(Charsets.UTF_8)
        val encrypted = RoomCrypto.encrypt(payload, key)
        val decrypted = RoomCrypto.decrypt(encrypted, key)
        assertNotNull(decrypted)
        assertArrayEquals(payload, decrypted)

        val wrongKey = RoomCrypto.deriveKey("000000")
        assertNull(RoomCrypto.decrypt(encrypted, wrongKey))
    }

    @Test
    fun `audio packet header encode decode roundtrip`() {
        val payload = byteArrayOf(1, 2, 3, 4, 5, 6, 7)
        val packet = Protocol.encodeAudioPacket(channel = 12, seq = 42, senderHash = 123456, encryptedPayload = payload)
        val decoded = Protocol.decodeAudioPacket(packet, packet.size)
        assertNotNull(decoded)
        assertEquals(12, decoded!!.channel)
        assertEquals(42, decoded.seq)
        assertEquals(123456, decoded.senderHash)
        assertArrayEquals(payload, decoded.encryptedPayload)
    }
}

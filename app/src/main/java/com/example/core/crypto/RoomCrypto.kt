package com.example.core.crypto

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Provides room-code-derived key authentication (HMAC-SHA256 challenge/response)
 * and low-latency AES-256-GCM encryption for local Wi-Fi packets.
 */
object RoomCrypto {
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private val secureRandom = SecureRandom()

    fun generateRoomCode(): String {
        val code = 100000 + secureRandom.nextInt(900000)
        return code.toString()
    }

    fun generateNonceHex(numBytes: Int = 16): String {
        val bytes = ByteArray(numBytes)
        secureRandom.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun deriveKey(roomCode: String, contextLabel: String = "trontalk-v1"): SecretKeySpec {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(contextLabel.toByteArray(Charsets.UTF_8))
        digest.update(":".toByteArray(Charsets.UTF_8))
        digest.update(roomCode.trim().toByteArray(Charsets.UTF_8))
        return SecretKeySpec(digest.digest(), "AES")
    }

    fun computeAuthProof(roomCode: String, nonceHex: String, peerId: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        val keySpec = SecretKeySpec(roomCode.trim().toByteArray(Charsets.UTF_8), "HmacSHA256")
        mac.init(keySpec)
        val payload = "$nonceHex|$peerId|TRONTALK_V1".toByteArray(Charsets.UTF_8)
        return mac.doFinal(payload).joinToString("") { "%02x".format(it) }
    }

    fun verifyAuthProof(roomCode: String, nonceHex: String, peerId: String, candidateHex: String): Boolean {
        val expected = computeAuthProof(roomCode, nonceHex, peerId)
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            candidateHex.toByteArray(Charsets.UTF_8),
        )
    }

    // Domain-separated host authentication, bound to the running room session and nonce.
    fun hostProof(roomCode: String, rootId: String, nonce: String, clientNonce: String = "", peerId: String = ""): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(roomCode.trim().toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val message = listOf("TRONTALK_ROOT_V2", rootId, nonce, clientNonce, peerId).joinToString("|")
        return mac.doFinal(message.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    fun verifyHostProof(roomCode: String, rootId: String, nonce: String, candidate: String, clientNonce: String = "", peerId: String = ""): Boolean {
        if (!rootId.matches(Regex("[a-f0-9-]{36}")) || !nonce.matches(Regex("[a-f0-9]{32}")) || !candidate.matches(Regex("[a-f0-9]{64}"))) return false
        return MessageDigest.isEqual(hostProof(roomCode, rootId, nonce, clientNonce, peerId).toByteArray(Charsets.UTF_8),
            candidate.toByteArray(Charsets.UTF_8))
    }

    fun encrypt(plain: ByteArray, key: SecretKeySpec, aad: ByteArray? = null): ByteArray {
        val iv = ByteArray(GCM_IV_BYTES)
        secureRandom.nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        if (aad != null) {
            cipher.updateAAD(aad)
        }
        val encrypted = cipher.doFinal(plain)
        return ByteArray(iv.size + encrypted.size).also { out ->
            System.arraycopy(iv, 0, out, 0, iv.size)
            System.arraycopy(encrypted, 0, out, iv.size, encrypted.size)
        }
    }

    fun decrypt(ivAndCipher: ByteArray, key: SecretKeySpec, aad: ByteArray? = null): ByteArray? {
        if (ivAndCipher.size <= GCM_IV_BYTES + 16) return null
        return runCatching {
            val iv = ivAndCipher.copyOfRange(0, GCM_IV_BYTES)
            val cipherBytes = ivAndCipher.copyOfRange(GCM_IV_BYTES, ivAndCipher.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            if (aad != null) {
                cipher.updateAAD(aad)
            }
            cipher.doFinal(cipherBytes)
        }.getOrNull()
    }
}

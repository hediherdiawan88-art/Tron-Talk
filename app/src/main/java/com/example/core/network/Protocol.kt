package com.example.core.network

import android.net.Uri
import com.example.domain.HotspotInfo
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.nio.ByteBuffer

object Protocol {
    const val MAGIC_AUDIO: Short = 0x5454 // "TT"
    const val VERSION: Byte = 1
    const val MAX_CONTROL_FRAME_BYTES = 64 * 1024

    const val DISCOVER_REQUEST = "TRONTALK_DISCOVER_V1"
    const val DISCOVER_REPLY_PREFIX = "TRONTALK_HOST_V1|"

    fun writeJsonFrame(out: DataOutputStream, json: JSONObject) {
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        synchronized(out) {
            out.writeInt(bytes.size)
            out.write(bytes)
            out.flush()
        }
    }

    fun readJsonFrame(input: DataInputStream): JSONObject? {
        val length = input.readInt()
        if (length <= 0 || length > MAX_CONTROL_FRAME_BYTES) return null
        val bytes = ByteArray(length)
        input.readFully(bytes)
        return JSONObject(String(bytes, Charsets.UTF_8))
    }

    data class AudioPacketHeader(
        val channel: Int,
        val seq: Int,
        val senderHash: Int,
        val encryptedPayload: ByteArray,
    )

    fun encodeAudioPacket(
        channel: Int,
        seq: Int,
        senderHash: Int,
        encryptedPayload: ByteArray,
    ): ByteArray {
        val buf = ByteBuffer.allocate(12 + encryptedPayload.size)
        buf.putShort(MAGIC_AUDIO)
        buf.put(VERSION)
        buf.put(channel.toByte())
        buf.putInt(seq)
        buf.putInt(senderHash)
        buf.put(encryptedPayload)
        return buf.array()
    }

    fun decodeAudioPacket(data: ByteArray, length: Int): AudioPacketHeader? {
        if (length < 12) return null
        val buf = ByteBuffer.wrap(data, 0, length)
        if (buf.short != MAGIC_AUDIO) return null
        if (buf.get() != VERSION) return null
        val channel = buf.get().toInt() and 0xFF
        val seq = buf.int
        val senderHash = buf.int
        val payload = ByteArray(length - 12)
        buf.get(payload)
        return AudioPacketHeader(channel, seq, senderHash, payload)
    }

    /**
     * Dynamically discovers candidate local IPv4 addresses without hardcoding any hotspot IP.
     * Prioritizes AP / Wi-Fi / P2P interfaces.
     */
    fun interfaceAddresses(): List<LocalAddressSelector.Address> {
        val result = mutableListOf<LocalAddressSelector.Address>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addresses = iface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val addr = addresses.nextElement()
                    if (addr is Inet4Address && addr.isSiteLocalAddress) {
                        addr.hostAddress?.let { result.add(LocalAddressSelector.Address(iface.name, it)) }
                    }
                }
            }
        }
        return result
    }

    fun getLocalIpv4Candidates(): List<String> =
        LocalAddressSelector.local(interfaceAddresses()).map { it.ip }.distinct()

    fun getPrimaryLocalIp(): String = getLocalIpv4Candidates().firstOrNull().orEmpty()

    fun buildQrPayload(info: HotspotInfo): String {
        val builder = Uri.Builder()
            .scheme("trontalk")
            .authority("v1")
            .appendQueryParameter("ip", info.hostIp)
            .appendQueryParameter("cp", info.controlPort.toString())
            .appendQueryParameter("ap", info.audioPort.toString())
            .appendQueryParameter("code", info.roomCode)
            .appendQueryParameter("name", info.roomName)
        if (info.ssid.isNotBlank()) {
            builder.appendQueryParameter("ssid", info.ssid)
        }
        if (info.passphrase.isNotBlank()) {
            builder.appendQueryParameter("psk", info.passphrase)
        }
        return builder.build().toString()
    }

    data class QrJoinData(
        val hostIp: String,
        val controlPort: Int,
        val audioPort: Int,
        val roomCode: String,
        val roomName: String,
        val ssid: String,
        val passphrase: String,
    )

    fun parseQrPayload(raw: String): QrJoinData? {
        return runCatching {
            val uri = Uri.parse(raw.trim())
            if (raw.length > 2048 || uri.scheme != "trontalk" || uri.authority != "v1") return null
            val ip = uri.getQueryParameter("ip")?.trim().orEmpty()
            val code = uri.getQueryParameter("code")?.trim().orEmpty()
            if (!SmartInvitePolicy.validAddress(ip) || !SmartInvitePolicy.validRoomCode(code)) return null
            val cp = uri.getQueryParameter("cp")?.toIntOrNull() ?: HotspotInfo.DEFAULT_CONTROL_PORT
            val ap = uri.getQueryParameter("ap")?.toIntOrNull() ?: HotspotInfo.DEFAULT_AUDIO_PORT
            if (cp !in 1..65535 || ap !in 1..65535) return null
            val ssid = uri.getQueryParameter("ssid").orEmpty()
            val psk = uri.getQueryParameter("psk").orEmpty()
            if ((ssid.isNotEmpty() || psk.isNotEmpty()) && !SmartInvitePolicy.validWifi(ssid, psk)) return null
            QrJoinData(
                hostIp = ip,
                controlPort = cp,
                audioPort = ap,
                roomCode = code,
                roomName = (uri.getQueryParameter("name") ?: "TRON-HOST").take(16),
                ssid = ssid,
                passphrase = psk,
            )
        }.getOrNull()
    }
}

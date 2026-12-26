package com.example.core.location

import com.example.core.crypto.RoomCrypto
import java.nio.ByteBuffer
import javax.crypto.spec.SecretKeySpec
import kotlin.math.*

/** Coordinates quantized to 0.01 degrees (~1km latitude), even with precise OS permission. */
data class ApproximatePoint(val latitude: Double, val longitude: Double) {
    companion object {
        fun from(latitude: Double, longitude: Double): ApproximatePoint? {
            if (!latitude.isFinite() || !longitude.isFinite() || latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
            return ApproximatePoint(round(latitude * 100) / 100, round(longitude * 100) / 100)
        }
    }
}
data class LocationUpdate(val senderId: String, val callSign: String, val channel: Int, val sentAt: Long, val point: ApproximatePoint?)
data class MemberMarker(val memberId: String, val callSign: String, val point: ApproximatePoint, val receivedAt: Long, val isSelf: Boolean = false)

/** AES-GCM, sender/channel authenticated. Only ciphertext goes through control frames. */
object LocationWire {
    const val KIND = "LOCATION_UPDATE"
    const val TTL_MS = 90000L
    const val HEX_LENGTH = 88 // AES-GCM IV 12 + payload 16 + tag 16
    private const val CLEAR = Int.MIN_VALUE
    private fun aad(senderId: String, channel: Int) = "TRONTALK_LOCATION_V1|$senderId|$channel".toByteArray(Charsets.UTF_8)
    fun encrypt(key: SecretKeySpec, senderId: String, channel: Int, point: ApproximatePoint?, timestampMs: Long): String? = runCatching {
        require(senderId.isNotBlank() && senderId.length <= 80 && channel in 1..16)
        val p = point?.let { ApproximatePoint.from(it.latitude, it.longitude) ?: error("Invalid point") }
        val payload = ByteBuffer.allocate(16).putLong(timestampMs)
            .putInt(p?.let { (it.latitude * 100).roundToInt() } ?: CLEAR)
            .putInt(p?.let { (it.longitude * 100).roundToInt() } ?: CLEAR).array()
        RoomCrypto.encrypt(payload, key, aad(senderId, channel)).joinToString("") { "%02x".format(it) }
    }.getOrNull()
    fun decrypt(key: SecretKeySpec, senderId: String, callSign: String, channel: Int, hex: String, now: Long = System.currentTimeMillis()): LocationUpdate? = runCatching {
        require(senderId.isNotBlank() && senderId.length <= 80 && channel in 1..16)
        require(hex.length == HEX_LENGTH && hex.all { it in "0123456789abcdef" })
        val raw = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val bytes = RoomCrypto.decrypt(raw, key, aad(senderId, channel)) ?: error("Location auth failed")
        require(bytes.size == 16)
        val b = ByteBuffer.wrap(bytes)
        val timestamp = b.long
        require(timestamp in (now - TTL_MS)..(now + TTL_MS))
        val lat = b.int
        val lon = b.int
        val point = if (lat == CLEAR && lon == CLEAR) null else ApproximatePoint.from(lat / 100.0, lon / 100.0) ?: error("Invalid coordinate")
        LocationUpdate(senderId, callSign.take(24), channel, timestamp, point)
    }.getOrNull()
}

class MemberLocationStore {
    private val markers = LinkedHashMap<String, MemberMarker>()
    private val versions = LinkedHashMap<String, Long>()
    @Synchronized fun accept(update: LocationUpdate, now: Long, selfId: String, activeChannel: Int): Boolean {
        if (update.channel != activeChannel || update.senderId.isBlank()) return false
        if (update.sentAt <= (versions[update.senderId] ?: Long.MIN_VALUE)) return false
        if (versions.size >= 128 && update.senderId !in versions) return false
        versions[update.senderId] = update.sentAt
        val p = update.point
        if (p == null) markers.remove(update.senderId)
        else markers[update.senderId] = MemberMarker(update.senderId, update.callSign, p, now, update.senderId == selfId)
        return true
    }
    @Synchronized fun snapshot(now: Long, members: Set<String>, selfId: String): List<MemberMarker> {
        markers.entries.removeAll { (_, marker) -> now - marker.receivedAt > LocationWire.TTL_MS || (marker.memberId != selfId && marker.memberId !in members) }
        return markers.values.toList()
    }
    @Synchronized fun clear() { markers.clear(); versions.clear() }
}
data class RelativePosition(val eastKm: Double, val northKm: Double) {
    val distanceKm get() = hypot(eastKm, northKm)
}
fun relativePosition(origin: ApproximatePoint, p: ApproximatePoint): RelativePosition {
    val lonDelta = ((p.longitude - origin.longitude + 540.0) % 360.0) - 180.0
    return RelativePosition(lonDelta * 111.32 * cos(Math.toRadians((origin.latitude + p.latitude) / 2)),
        (p.latitude - origin.latitude) * 110.574)
}

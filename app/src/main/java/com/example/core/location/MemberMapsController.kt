package com.example.core.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

data class MemberMapRoom(val channel: Int, val callSign: String, val memberIds: Set<String>, val connected: Boolean, val visible: Boolean)
data class MemberMapState(val connected: Boolean = false, val sharing: Boolean = false,
    val channel: Int = 1, val markers: List<MemberMarker> = emptyList(), val status: String = "Peta anggota aktif setelah bergabung ke ruangan.")

class MemberMapsController(private val context: Context, private val scope: CoroutineScope, private val selfId: String,
    private val room: () -> MemberMapRoom, private val send: (channel: Int, point: ApproximatePoint?, timestampMs: Long) -> Unit) {
    private val store = MemberLocationStore()
    private val _state = MutableStateFlow(MemberMapState())
    val state: StateFlow<MemberMapState> = _state.asStateFlow()
    private var publishJob: Job? = null
    private var pollJob: Job? = null
    private var sharedChannel = 0
    private var lastTimestamp = 0L
    @Volatile private var alive = true
    private val generation = java.util.concurrent.atomic.AtomicInteger()

    fun hasPermission() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun open() {
        refresh()
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (isActive && alive) {
                delay(2000)
                val r = room()
                if (!r.connected || !r.visible) { stopAndClear(); break }
                else if (sharedChannel != 0 && sharedChannel != r.channel) stopAndClear()
                else refresh()
            }
        }
    }
    fun receive(update: LocationUpdate) {
        // Transport callback may run on IO. Serialize with lifecycle and outbound publishing.
        val receivedGeneration = generation.get()
        scope.launch {
            val r = room()
            if (receivedGeneration != generation.get() || !alive || !r.connected || !r.visible || update.channel != r.channel ||
                (update.senderId != selfId && update.senderId !in r.memberIds)) return@launch
            if (store.accept(update, SystemClock.elapsedRealtime(), selfId, r.channel)) refresh()
        }
    }
    fun startSharing() {
        val r = room()
        if (!r.connected || !r.visible) { _state.value = _state.value.copy(status="Gabung ke ruangan nyata terlebih dahulu."); return }
        if (!hasPermission()) { _state.value = _state.value.copy(status="Izin lokasi diperlukan."); return }
        if (publishJob?.isActive == true) return
        open()
        sharedChannel = r.channel
        _state.value = _state.value.copy(sharing=true, status="Mencari lokasi perkiraan…")
        publishJob = scope.launch {
            while (isActive && alive && sharedChannel != 0) {
                val start = room()
                if (!start.connected || !start.visible || !hasPermission() || start.channel != sharedChannel) {
                    stopAndClear()
                    break
                }
                val loc = currentLocation()
                val now = room()
                if (!isActive || !now.connected || !now.visible || sharedChannel != now.channel || !hasPermission()) break
                val p = loc?.let { ApproximatePoint.from(it.latitude, it.longitude) }
                if (p != null) {
                    val ts = nextTimestamp()
                    send(now.channel, p, ts)
                    store.accept(LocationUpdate(selfId, now.callSign, now.channel, ts, p), SystemClock.elapsedRealtime(), selfId, now.channel)
                    _state.value = _state.value.copy(status="Berbagi lokasi perkiraan · hanya channel ini.")
                } else {
                    _state.value = _state.value.copy(status="Belum ada lokasi segar. Coba aktifkan layanan lokasi.")
                }
                refresh()
                delay(20000)
            }
        }
    }
    fun stopSharing() {
        publishJob?.cancel(); publishJob = null
        val channel = sharedChannel
        sharedChannel = 0
        val r = room()
        if (channel != 0) {
            val ts = nextTimestamp()
            if (r.connected && r.channel == channel) send(channel, null, ts)
            store.accept(LocationUpdate(selfId, r.callSign, channel, ts, null), SystemClock.elapsedRealtime(), selfId, channel)
        }
        _state.value = _state.value.copy(sharing=false, status="Lokasi saya tidak dibagikan.")
        refresh()
    }
    fun stopAndClear() {
        generation.incrementAndGet()
        if (sharedChannel != 0) stopSharing()
        store.clear()
        refresh()
    }
    fun close() { stopAndClear(); alive = false; pollJob?.cancel(); pollJob = null }

    private fun nextTimestamp(): Long {
        lastTimestamp = maxOf(System.currentTimeMillis(), lastTimestamp + 1)
        return lastTimestamp
    }
    private fun refresh() {
        val r = room()
        _state.value = _state.value.copy(connected=r.connected, channel=r.channel,
            markers=if (r.connected && r.visible) store.snapshot(SystemClock.elapsedRealtime(), r.memberIds, selfId) else emptyList())
    }
    private suspend fun currentLocation(): Location? {
        if (!hasPermission()) return null
        val manager = context.getSystemService(LocationManager::class.java)
        val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        fun fresh(loc: Location?): Location? = loc?.takeIf {
            val age = SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos
            age in 0..90_000_000_000L
        }
        providers.mapNotNull { runCatching { fresh(manager.getLastKnownLocation(it)) }.getOrNull() }
            .maxByOrNull { it.elapsedRealtimeNanos }?.let { return it }
        if (Build.VERSION.SDK_INT < 30) return null
        for (p in providers) {
            val loc = withTimeoutOrNull(8000L) {
                suspendCancellableCoroutine<Location?> { continuation ->
                    val signal = CancellationSignal()
                    continuation.invokeOnCancellation { signal.cancel() }
                    try {
                        manager.getCurrentLocation(p, signal, ContextCompat.getMainExecutor(context)) {
                            if (continuation.isActive) continuation.resume(fresh(it))
                        }
                    } catch (_: Exception) {
                        if (continuation.isActive) continuation.resume(null)
                    }
                }
            }
            if (loc != null) return loc
        }
        return null
    }
}

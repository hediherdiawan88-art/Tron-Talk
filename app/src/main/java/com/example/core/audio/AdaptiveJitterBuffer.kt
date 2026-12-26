package com.example.core.audio

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

/** Bounded, sequence-aware 20ms packet queue with monotonic playout. */
class AdaptiveJitterBuffer(
    private val frameMs: Long = 20,
    private val minFrames: Int = 2,
    private val maxFrames: Int = 8,
    private val maxPackets: Int = 32,
    private val idleMs: Long = 260,
) {
    sealed interface Result {
        data class Frame(val bytes: ByteArray) : Result
        data object Missing : Result
        data object Wait : Result
        data object Idle : Result
    }

    init {
        require(frameMs > 0 && minFrames > 0 && maxFrames >= minFrames)
        require(maxPackets > maxFrames && idleMs >= frameMs * maxFrames)
    }

    private val packets = HashMap<Int, ByteArray>()
    private var expected: Int? = null
    private var firstArrival = 0L
    private var lastArrival = 0L
    private var latestSeq: Int? = null
    private var latestSeqArrival = 0L
    private var nextPlayout = 0L
    private var started = false
    private var jitterMs = 0.0
    private var consecutiveMissing = 0
    private var rebuffered = false
    private var appliedDelayFrames = minFrames

    val targetDelayFrames: Int
        @Synchronized get() = (minFrames + ceil(3 * jitterMs / frameMs).toInt()).coerceIn(minFrames, maxFrames)

    val queuedPackets: Int
        @Synchronized get() = packets.size

    /** Clears queued/clock state; learned jitter can persist across bursts of the same stream. */
    @Synchronized
    fun reset(keepEstimate: Boolean = false) {
        packets.clear()
        expected = null
        latestSeq = null
        firstArrival = 0
        lastArrival = 0
        latestSeqArrival = 0
        nextPlayout = 0
        started = false
        consecutiveMissing = 0
        rebuffered = false
        appliedDelayFrames = minFrames
        if (!keepEstimate) jitterMs = 0.0
    }

    /** True when accepted. Frames arrive already authenticated by the transport. */
    @Synchronized
    fun offer(sequence: Int, bytes: ByteArray, nowMs: Long): Boolean {
        if (bytes.isEmpty() || bytes.size > 2048) return false
        if (expected != null && nowMs - lastArrival >= idleMs) reset(keepEstimate = true)
        val current = expected
        if (current == null) {
            expected = sequence
            firstArrival = nowMs
        } else {
            // Signed subtraction gives wraparound ordering within our small window.
            val ahead = sequence - current
            if (ahead < 0) {
                if (started || ahead < -maxFrames || packets.keys.any { it - sequence >= maxPackets }) return false
                expected = sequence
            } else if (ahead >= maxPackets) return false
        }
        if (packets.containsKey(sequence) || packets.size >= maxPackets) return false
        packets[sequence] = bytes.copyOf()
        val lastSeq = latestSeq
        if (lastSeq != null) {
            val delta = sequence - lastSeq
            if (delta in 1 until maxPackets) {
                val variation = abs((nowMs - latestSeqArrival).toDouble() - delta * frameMs)
                jitterMs += (variation.coerceAtMost(frameMs * maxFrames.toDouble()) - jitterMs) / 12.0
            }
            if (delta > 0) {
                latestSeq = sequence
                latestSeqArrival = nowMs
            }
        } else {
            latestSeq = sequence
            latestSeqArrival = nowMs
        }
        lastArrival = nowMs
        return true
    }

    @Synchronized
    fun poll(nowMs: Long): Result {
        val seq = expected ?: return Result.Idle
        if (packets.isEmpty() && nowMs - lastArrival >= idleMs) {
            reset(keepEstimate = true)
            return Result.Idle
        }
        if (!started) {
            appliedDelayFrames = targetDelayFrames
            val startAt = firstArrival + frameMs * appliedDelayFrames
            if (nowMs < startAt) return Result.Wait
            started = true
            nextPlayout = startAt
        }
        if (nowMs < nextPlayout) return Result.Wait
        // Skip stale frames after a consumer stall rather than play a rapid burst.
        val skipped = ((nowMs - nextPlayout) / frameMs).coerceAtLeast(0)
        var playSeq = seq
        if (skipped >= maxPackets) {
            reset(keepEstimate = true)
            return Result.Idle
        } else if (skipped > 0) {
            playSeq += skipped.toInt()
            packets.keys.removeAll { it - playSeq < 0 }
            expected = playSeq
        }
        // One bounded rebuffer when jitter grew and sustained loss suggests starvation.
        if (packets[playSeq] == null && consecutiveMissing >= 2 && !rebuffered && targetDelayFrames > appliedDelayFrames) {
            nextPlayout = nowMs + (targetDelayFrames - appliedDelayFrames) * frameMs
            appliedDelayFrames = targetDelayFrames
            rebuffered = true
            return Result.Wait
        }
        val packet = packets.remove(playSeq)
        expected = playSeq + 1
        nextPlayout = max(nextPlayout + (skipped + 1) * frameMs, nowMs + 1L)
        if (packet == null) {
            consecutiveMissing++
            return Result.Missing
        }
        consecutiveMissing = 0
        return Result.Frame(packet)
    }
}

package com.example

import com.example.core.audio.AdaptiveJitterBuffer
import com.example.core.audio.AdaptiveJitterBuffer.Result
import org.junit.Assert.*
import org.junit.Test

class AdaptiveJitterBufferTest {
    private fun frame(b: AdaptiveJitterBuffer, at: Long): Int {
        return (b.poll(at) as Result.Frame).bytes[0].toInt()
    }

    @Test fun reordersBeforeAndAfterStartup() {
        val b = AdaptiveJitterBuffer()
        assertTrue(b.offer(10, byteArrayOf(10), 0))
        assertTrue(b.offer(12, byteArrayOf(12), 40))
        assertTrue(b.offer(11, byteArrayOf(11), 45))
        assertFalse(b.offer(11, byteArrayOf(99), 45))
        assertEquals(Result.Wait, b.poll(39))
        assertEquals(10, frame(b, 40))
        assertEquals(11, frame(b, 60))
        assertEquals(12, frame(b, 80))
        assertFalse(b.offer(11, byteArrayOf(11), 90))
    }

    @Test fun wrapsSequenceAndConcealsLoss() {
        val b = AdaptiveJitterBuffer()
        b.offer(Int.MAX_VALUE, byteArrayOf(1), 0)
        b.offer(Int.MIN_VALUE + 1, byteArrayOf(3), 40)
        assertEquals(1, frame(b, 40))
        assertEquals(Result.Missing, b.poll(60))
        assertEquals(3, frame(b, 80))
    }

    @Test fun boundsMemoryAndRecoversAfterIdle() {
        val b = AdaptiveJitterBuffer()
        assertTrue(b.offer(1, byteArrayOf(1), 0))
        assertFalse(b.offer(10000, byteArrayOf(2), 10))
        assertFalse(b.offer(2, ByteArray(2049), 10))
        assertEquals(1, b.queuedPackets)
        assertEquals(Result.Idle, b.poll(1000))
        assertTrue(b.offer(10000, byteArrayOf(7), 1500))
        assertEquals(7, frame(b, 1540))
    }

    @Test fun adaptsTargetToArrivalVariation() {
        val b = AdaptiveJitterBuffer()
        b.offer(1, byteArrayOf(1), 0)
        b.offer(2, byteArrayOf(2), 70)
        b.offer(3, byteArrayOf(3), 75)
        assertTrue(b.targetDelayFrames > 2)
        assertTrue(b.targetDelayFrames <= 8)
        assertEquals(Result.Wait, b.poll(40))
        b.reset()
        assertEquals(2, b.targetDelayFrames)
        assertEquals(0, b.queuedPackets)
    }
}

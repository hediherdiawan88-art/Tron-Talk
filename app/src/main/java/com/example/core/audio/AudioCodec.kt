package com.example.core.audio

import android.media.MediaCodecList
import android.os.Build

/**
 * Clean codec abstraction so a native libopus JNI backend can be swapped in
 * without changing the network relay or AudioRecord/AudioTrack loop.
 */
enum class AudioCodecMode { ADPCM_V1, OPUS_V2 }

interface AudioCodec : AutoCloseable {
    val label: String
    val sampleRate: Int
    val frameSamples: Int
    fun encode(pcm: ShortArray): ByteArray
    fun decode(encoded: ByteArray): ShortArray
    fun beginTransmit() {}
    fun resetDecoder() {}
    override fun close() {}
}

object AudioCodecCapability {
    fun hasPlatformOpusCodec(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return runCatching {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            val hasEncoder = list.codecInfos.any { info ->
                info.isEncoder && info.supportedTypes.any { it.equals("audio/opus", ignoreCase = true) }
            }
            val hasDecoder = list.codecInfos.any { info ->
                !info.isEncoder && info.supportedTypes.any { it.equals("audio/opus", ignoreCase = true) }
            }
            hasEncoder && hasDecoder
        }.getOrDefault(false)
    }
}

/**
 * Self-contained IMA-ADPCM 4:1 voice codec (16 kHz mono, 20 ms = 320 samples -> 165 bytes).
 * Each frame carries its own predictor state so dropped UDP packets never corrupt later frames.
 */
class ImaAdpcmCodec(
    override val sampleRate: Int = 16000,
    override val frameSamples: Int = 320,
) : AudioCodec {

    override val label: String = "IMA-ADPCM 4:1 (16kHz)"

    override fun encode(pcm: ShortArray): ByteArray {
        if (pcm.isEmpty()) return ByteArray(0)
        var predictor = pcm[0].toInt()
        var index = 0
        val sampleCount = pcm.size
        val packedSize = (sampleCount + 1) / 2
        // Header: 2 bytes predictor LE, 1 byte step index, 2 bytes sample count LE
        val out = ByteArray(5 + packedSize)
        out[0] = (predictor and 0xFF).toByte()
        out[1] = ((predictor shr 8) and 0xFF).toByte()
        out[2] = index.toByte()
        out[3] = (sampleCount and 0xFF).toByte()
        out[4] = ((sampleCount shr 8) and 0xFF).toByte()

        var outPos = 5
        var highNibble = false
        var currentByte = 0

        for (i in 0 until sampleCount) {
            val diff = pcm[i].toInt() - predictor
            var code = 0
            var absDiff = diff
            if (absDiff < 0) {
                code = 8
                absDiff = -absDiff
            }
            val step = STEP_TABLE[index]
            var delta = step shr 3
            var remaining = absDiff
            if (remaining >= step) {
                code = code or 4
                remaining -= step
                delta += step
            }
            if (remaining >= (step shr 1)) {
                code = code or 2
                remaining -= (step shr 1)
                delta += (step shr 1)
            }
            if (remaining >= (step shr 2)) {
                code = code or 1
                delta += (step shr 2)
            }
            predictor += if ((code and 8) != 0) -delta else delta
            predictor = predictor.coerceIn(-32768, 32767)
            index = (index + INDEX_TABLE[code]).coerceIn(0, 88)

            if (!highNibble) {
                currentByte = code and 0x0F
                highNibble = true
            } else {
                out[outPos++] = (currentByte or ((code and 0x0F) shl 4)).toByte()
                highNibble = false
            }
        }
        if (highNibble && outPos < out.size) {
            out[outPos] = currentByte.toByte()
        }
        return out
    }

    override fun decode(encoded: ByteArray): ShortArray {
        if (encoded.size < 5) return ShortArray(0)
        var predictor = ((encoded[1].toInt() shl 8) or (encoded[0].toInt() and 0xFF)).toShort().toInt()
        var index = (encoded[2].toInt() and 0xFF).coerceIn(0, 88)
        val sampleCount = (encoded[3].toInt() and 0xFF) or ((encoded[4].toInt() and 0xFF) shl 8)
        val maxSamples = (encoded.size - 5) * 2
        val count = sampleCount.coerceIn(0, maxSamples)
        val out = ShortArray(count)

        var inPos = 5
        var highNibble = false
        var packed = 0
        for (i in 0 until count) {
            val code = if (!highNibble) {
                packed = encoded[inPos++].toInt() and 0xFF
                highNibble = true
                packed and 0x0F
            } else {
                highNibble = false
                (packed shr 4) and 0x0F
            }
            val step = STEP_TABLE[index]
            var delta = step shr 3
            if ((code and 4) != 0) delta += step
            if ((code and 2) != 0) delta += (step shr 1)
            if ((code and 1) != 0) delta += (step shr 2)
            predictor += if ((code and 8) != 0) -delta else delta
            predictor = predictor.coerceIn(-32768, 32767)
            index = (index + INDEX_TABLE[code]).coerceIn(0, 88)
            out[i] = predictor.toShort()
        }
        return out
    }

    companion object {
        private val INDEX_TABLE = intArrayOf(
            -1, -1, -1, -1, 2, 4, 6, 8,
            -1, -1, -1, -1, 2, 4, 6, 8,
        )

        private val STEP_TABLE = intArrayOf(
            7, 8, 9, 10, 11, 12, 13, 14, 16, 17,
            19, 21, 23, 25, 28, 31, 34, 37, 41, 45,
            50, 55, 60, 66, 73, 80, 88, 97, 107, 118,
            130, 143, 157, 173, 190, 209, 230, 253, 279, 307,
            337, 371, 408, 449, 494, 544, 598, 658, 724, 796,
            876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066,
            2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358,
            5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899,
            15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767,
        )
    }
}

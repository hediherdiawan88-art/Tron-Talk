package com.example.core.audio

import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Native MediaCodec Opus; transport MUST negotiate OPUS_V2 with all peers first.
 * Raw Opus packets, 20ms, 48kHz mono, 24kbps. Resamples the existing 16kHz PCM
 * radio engine. V1 remains ADPCM; no silent decoding/encoding fallback.
 */
class AndroidOpusCodec private constructor(
    private var encoder: MediaCodec,
    private var decoder: MediaCodec,
) : AudioCodec {
    override val label = "Native Opus (24 kbps)"
    override val sampleRate = 16_000
    override val frameSamples = 320
    private val encoderLock = Any()
    private val decoderLock = Any()
    private var encoderPts = 0L
    private var decoderPts = 0L
    @Volatile private var closed = false

    override fun beginTransmit() {
        synchronized(encoderLock) {
            check(!closed)
            // Recreate to discard anything left from the previous talk burst.
            closeCodec(encoder)
            encoder = createEncoder()
            encoderPts = 0L
        }
    }

    override fun resetDecoder() {
        synchronized(decoderLock) {
            if (closed) return
            // Recreate for a clean stream including codec-specific data.
            closeCodec(decoder)
            decoder = createDecoder()
            decoderPts = 0L
        }
    }

    override fun encode(pcm: ShortArray): ByteArray = synchronized(encoderLock) {
        if (closed || pcm.size != frameSamples) return@synchronized ByteArray(0)
        val index = encoder.dequeueInputBuffer(IO_TIMEOUT_US)
        if (index < 0) return@synchronized readPacket(encoder)
        val input = checkNotNull(encoder.getInputBuffer(index))
        input.clear()
        input.order(ByteOrder.LITTLE_ENDIAN)
        for (i in pcm.indices) {
            val a = pcm[i].toInt()
            val b = pcm.getOrElse(i + 1) { pcm[i] }.toInt()
            input.putShort(a.toShort())
            input.putShort(((a * 2 + b) / 3).toShort())
            input.putShort(((a + b * 2) / 3).toShort())
        }
        encoder.queueInputBuffer(index, 0, NATIVE_FRAME_SAMPLES * 2, encoderPts, 0)
        encoderPts += FRAME_US
        readPacket(encoder)
    }

    override fun decode(encoded: ByteArray): ShortArray = synchronized(decoderLock) {
        if (closed || encoded.isEmpty() || encoded.size > MAX_OPUS_PACKET_BYTES) return@synchronized ShortArray(0)
        val index = decoder.dequeueInputBuffer(IO_TIMEOUT_US)
        if (index >= 0) {
            val input = checkNotNull(decoder.getInputBuffer(index))
            input.clear()
            check(encoded.size <= input.remaining())
            input.put(encoded)
            decoder.queueInputBuffer(index, 0, encoded.size, decoderPts, 0)
            decoderPts += FRAME_US
        }
        val raw = readPacket(decoder)
        if (raw.isEmpty()) return@synchronized ShortArray(0)
        val b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        ShortArray((raw.size / 6).coerceAtMost(frameSamples)) {
            ((b.short.toInt() + b.short.toInt() + b.short.toInt()) / 3).toShort()
        }
    }

    override fun close() {
        synchronized(encoderLock) {
            synchronized(decoderLock) {
                if (!closed) {
                    closed = true
                    closeCodec(encoder)
                    closeCodec(decoder)
                }
            }
        }
    }

    companion object {
        private const val MIME = "audio/opus"
        private const val NATIVE_RATE = 48_000
        private const val NATIVE_FRAME_SAMPLES = 960
        private const val FRAME_US = 20_000L
        private const val IO_TIMEOUT_US = 8_000L
        private const val MAX_OPUS_PACKET_BYTES = 1275

        fun tryCreate(): AndroidOpusCodec? {
            if (!AudioCodecCapability.hasPlatformOpusCodec()) return null
            var encoder: MediaCodec? = null
            var decoder: MediaCodec? = null
            return try {
                val e = createEncoder().also { encoder = it }
                val d = createDecoder().also { decoder = it }
                AndroidOpusCodec(e, d)
            } catch (_: Exception) {
                encoder?.let(::closeCodec)
                decoder?.let(::closeCodec)
                null
            }
        }

        private fun createEncoder(): MediaCodec {
            val format = MediaFormat.createAudioFormat(MIME, NATIVE_RATE, 1).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, 24_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, NATIVE_FRAME_SAMPLES * 2)
            }
            return create(format, true)
        }

        private fun createDecoder(): MediaCodec {
            val format = MediaFormat.createAudioFormat(MIME, NATIVE_RATE, 1).apply {
                // OpusHead: v1, mono, no receiver pre-skip, raw packets.
                // Additional CSD buffers are native-order nanosecond values.
                val head = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN).apply {
                    put("OpusHead".toByteArray(Charsets.US_ASCII))
                    put(1.toByte()); put(1.toByte()); putShort(0.toShort())
                    putInt(NATIVE_RATE); putShort(0.toShort()); put(0.toByte()); flip()
                }
                setByteBuffer("csd-0", head)
                setByteBuffer("csd-1", nativeLong(0L))
                setByteBuffer("csd-2", nativeLong(80_000_000L))
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, MAX_OPUS_PACKET_BYTES)
            }
            return create(format, false)
        }

        private fun nativeLong(value: Long): ByteBuffer =
            ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).apply { putLong(value); flip() }

        private fun create(format: MediaFormat, encoder: Boolean): MediaCodec {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            val name = if (encoder) list.findEncoderForFormat(format) else list.findDecoderForFormat(format)
            checkNotNull(name) { "Native Opus unavailable for 48kHz mono" }
            val codec = MediaCodec.createByCodecName(name)
            return try {
                codec.configure(format, null, null, if (encoder) MediaCodec.CONFIGURE_FLAG_ENCODE else 0)
                codec.start()
                codec
            } catch (e: Exception) {
                closeCodec(codec)
                throw e
            }
        }

        private fun closeCodec(codec: MediaCodec) {
            runCatching { codec.stop() }
            runCatching { codec.release() }
        }

        private fun readPacket(codec: MediaCodec): ByteArray {
            val info = MediaCodec.BufferInfo()
            repeat(4) {
                val index = codec.dequeueOutputBuffer(info, if (it == 0) IO_TIMEOUT_US else 0)
                if (index == MediaCodec.INFO_TRY_AGAIN_LATER) return ByteArray(0)
                if (index >= 0) {
                    val bytes = try {
                        if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0 || info.size <= 0) {
                            ByteArray(0)
                        } else {
                            val output = checkNotNull(codec.getOutputBuffer(index)).duplicate()
                            output.position(info.offset)
                            output.limit(info.offset + info.size)
                            ByteArray(info.size).also { output.get(it) }
                        }
                    } finally { codec.releaseOutputBuffer(index, false) }
                    if (bytes.isNotEmpty()) return bytes
                }
            }
            return ByteArray(0)
        }
    }
}

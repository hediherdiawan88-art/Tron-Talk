package com.example.core.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.SystemClock
import com.example.domain.AudioOutputMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Low-latency half-duplex AudioRecord / AudioTrack engine.
 * Strictly opens/starts the microphone only while PTT is actively transmitting,
 * and never records or writes audio to disk.
 */
class PttAudioEngine(
    context: Context,
    codec: AudioCodec = ImaAdpcmCodec(),
) {
    @Volatile private var codec: AudioCodec = codec
    private val codecLock = Any()
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val isRecording = AtomicBoolean(false)
    private var recordJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var gainControl: AutomaticGainControl? = null

    private var audioTrack: AudioTrack? = null
    private val trackLock = Any()
    private val jitter = AdaptiveJitterBuffer()
    private val playbackLock = Any()
    private var playbackJob: Job? = null
    private var activeStream: Int? = null
    @Volatile private var playbackWaveform: ((List<Float>) -> Unit)? = null
    private val legacySequence = AtomicInteger()
    private val playbackGeneration = AtomicInteger()
    private val recordGeneration = AtomicInteger()
    private val recorderLock = Any()

    /**
     * Only OPUS_V2 rooms that negotiated support on every endpoint may select it.
     * If unavailable, returns false rather than sending incompatible ADPCM.
     * The session owner can then negotiate ADPCM_V1 explicitly.
     */
    fun selectCodec(mode: AudioCodecMode, confirmedByAllPeers: Boolean = false): Boolean {
        synchronized(codecLock) {
            if (isRecording.get()) return false
            if (mode == AudioCodecMode.OPUS_V2 && !confirmedByAllPeers) return false
            if ((mode == AudioCodecMode.OPUS_V2) == (codec is AndroidOpusCodec)) return true
            val next = when (mode) {
                AudioCodecMode.ADPCM_V1 -> ImaAdpcmCodec()
                AudioCodecMode.OPUS_V2 -> AndroidOpusCodec.tryCreate() ?: return false
            }
            resetPlayback()
            val previous = codec
            codec = next
            runCatching { previous.close() }
            return true
        }
    }

    fun currentCodecLabel(): String = codec.label

    fun resetPlayback() {
        synchronized(playbackLock) {
            playbackGeneration.incrementAndGet()
            activeStream = null
            jitter.reset()
            playbackWaveform = null
            playbackJob?.cancel()
            playbackJob = null
        }
        synchronized(trackLock) {
            runCatching {
                audioTrack?.pause()
                audioTrack?.flush()
                audioTrack?.stop()
                audioTrack?.release()
            }
            audioTrack = null
        }
    }

    @Volatile
    private var playbackVolume: Float = 0.8f

    @Volatile
    private var micSensitivity: Float = 1.0f

    @Volatile
    private var noiseSuppressionEnabled: Boolean = true

    fun configure(
        volume: Float,
        micGain: Float,
        noiseSuppression: Boolean,
        outputMode: AudioOutputMode,
    ) {
        playbackVolume = volume.coerceIn(0f, 1f)
        micSensitivity = micGain.coerceIn(0.4f, 2.2f)
        noiseSuppressionEnabled = noiseSuppression
        applyAudioRouting(outputMode)
        synchronized(trackLock) {
            audioTrack?.setVolume(playbackVolume)
        }
    }

    @Suppress("DEPRECATION")
    private fun applyAudioRouting(outputMode: AudioOutputMode) {
        runCatching {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val desiredType = if (outputMode == AudioOutputMode.SPEAKER) {
                    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                } else {
                    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                }
                val target = audioManager.availableCommunicationDevices.firstOrNull {
                    it.type == desiredType
                }
                if (target != null) {
                    audioManager.setCommunicationDevice(target)
                }
            } else {
                audioManager.isSpeakerphoneOn = (outputMode == AudioOutputMode.SPEAKER)
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun startTransmit(
        onEncodedFrame: (ByteArray) -> Unit,
        onWaveform: (List<Float>) -> Unit,
        onError: (String) -> Unit,
    ) {
        synchronized(recorderLock) {
        val (selectedCodec, generation) = synchronized(codecLock) {
            if (isRecording.getAndSet(true)) return
            codec to recordGeneration.incrementAndGet()
        }
        resetPlayback()
        recordJob = scope.launch {
            val sampleRate = selectedCodec.sampleRate
            val frameSamples = selectedCodec.frameSamples
            val recorder = runCatching {
                val minBuf = AudioRecord.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(frameSamples * 4)
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2,
                )
            }.getOrNull()

            if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder?.release()
                synchronized(recorderLock) {
                    if (generation == recordGeneration.get()) {
                        isRecording.set(false)
                        onError("Mikrofon tidak dapat diinisialisasi.")
                    }
                }
                return@launch
            }

            val pcm = ShortArray(frameSamples)
            try {
                synchronized(recorderLock) {
                    if (!isRecording.get() || generation != recordGeneration.get()) {
                        recorder.release()
                        return@launch
                    }
                    audioRecord = recorder
                    attachAudioEffects(recorder.audioSessionId)
                    selectedCodec.beginTransmit()
                    recorder.startRecording()
                }
                while (isActive && isRecording.get() && generation == recordGeneration.get()) {
                    var readTotal = 0
                    while (readTotal < frameSamples && isActive && isRecording.get()) {
                        val read = recorder.read(pcm, readTotal, frameSamples - readTotal)
                        if (read < 0 && generation == recordGeneration.get() && isRecording.get()) {
                            error("Pembacaan mikrofon gagal: " + read)
                        }
                        if (read <= 0) break
                        readTotal += read
                    }
                    if (readTotal <= 0 || readTotal < frameSamples || !isRecording.get() || generation != recordGeneration.get()) continue

                    var sumSq = 0.0
                    val gain = micSensitivity
                    for (i in 0 until readTotal) {
                        val scaled = (pcm[i] * gain).toInt().coerceIn(-32768, 32767)
                        pcm[i] = scaled.toShort()
                        sumSq += scaled.toDouble() * scaled.toDouble()
                    }
                    val rms = sqrt(sumSq / readTotal) / 32768.0
                    // Simple soft noise gate when noise suppression is enabled
                    if (noiseSuppressionEnabled && rms < 0.008) {
                        for (i in 0 until readTotal) pcm[i] = 0
                    }

                    onWaveform(buildWaveformBars(pcm, readTotal))
                    val encoded = selectedCodec.encode(pcm)
                    if (encoded.isNotEmpty() && isRecording.get() && generation == recordGeneration.get()) {
                        onEncodedFrame(encoded)
                    }
                }
            } catch (e: Exception) {
                if (generation == recordGeneration.get()) onError("Gangguan mikrofon: ${e.message ?: "error"}")
            } finally {
                synchronized(recorderLock) {
                    if (generation == recordGeneration.get()) {
                        releaseRecorderOnly()
                        isRecording.set(false)
                    }
                }
            }
        }
        }
    }

    private fun attachAudioEffects(sessionId: Int) {
        if (noiseSuppressionEnabled && NoiseSuppressor.isAvailable()) {
            noiseSuppressor = runCatching {
                NoiseSuppressor.create(sessionId)?.apply { enabled = true }
            }.getOrNull()
        }
        if (AcousticEchoCanceler.isAvailable()) {
            echoCanceler = runCatching {
                AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
            }.getOrNull()
        }
        if (AutomaticGainControl.isAvailable()) {
            gainControl = runCatching {
                AutomaticGainControl.create(sessionId)?.apply { enabled = true }
            }.getOrNull()
        }
    }

    fun stopTransmit() {
        synchronized(recorderLock) {
            isRecording.set(false)
            recordGeneration.incrementAndGet()
            recordJob?.cancel()
            recordJob = null
            releaseRecorderOnly()
        }
    }

    private fun releaseRecorderOnly() {
        runCatching { noiseSuppressor?.release() }
        noiseSuppressor = null
        runCatching { echoCanceler?.release() }
        echoCanceler = null
        runCatching { gainControl?.release() }
        gainControl = null
        runCatching {
            audioRecord?.let {
                if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    it.stop()
                }
                it.release()
            }
        }
        audioRecord = null
    }

    /** Legacy arrival-order API: still buffered; sequence loss detection requires the overload. */
    fun playEncodedFrame(encoded: ByteArray, onWaveform: (List<Float>) -> Unit) =
        playEncodedFrame(encoded, legacySequence.incrementAndGet(), 0, onWaveform)

    /**
     * Receiver calls with authenticated sender and original transport sequence.
     * Reset on floor/channel/reconnect transitions so queued voice cannot bleed
     * over to another session.
     */
    fun playEncodedFrame(encoded: ByteArray, seq: Int, senderHash: Int, onWaveform: (List<Float>) -> Unit) {
        if (isRecording.get()) return
        synchronized(playbackLock) {
            if (activeStream != senderHash) {
                jitter.reset()
                activeStream = senderHash
                playbackGeneration.incrementAndGet()
                playbackJob?.cancel()
                playbackJob = null
                synchronized(trackLock) {
                    runCatching { audioTrack?.pause(); audioTrack?.flush(); audioTrack?.release() }
                    audioTrack = null
                }
                runCatching { codec.resetDecoder() }
            }
            playbackWaveform = onWaveform
            if (!jitter.offer(seq, encoded, SystemClock.elapsedRealtime())) return
            if (playbackJob?.isActive == true) return
            val token = playbackGeneration.get()
            playbackJob = scope.launch {
                while (isActive && token == playbackGeneration.get()) {
                    val result = jitter.poll(SystemClock.elapsedRealtime())
                    if (result is AdaptiveJitterBuffer.Result.Idle) {
                        // Mark idle only after a final synchronized check; an
                        // arrival racing the poll must start a new consumer.
                        synchronized(playbackLock) {
                            if (token == playbackGeneration.get() && jitter.queuedPackets == 0) {
                                playbackJob = null
                                runCatching { codec.resetDecoder() }
                                return@launch
                            }
                        }
                        continue
                    }
                    if (result is AdaptiveJitterBuffer.Result.Wait) {
                        delay(4)
                        continue
                    }
                    val current = codec
                    val pcm = when (result) {
                        is AdaptiveJitterBuffer.Result.Frame -> runCatching { current.decode(result.bytes) }.getOrElse { ShortArray(current.frameSamples) }
                        AdaptiveJitterBuffer.Result.Missing -> ShortArray(current.frameSamples)
                        else -> ShortArray(0)
                    }
                    if (pcm.isNotEmpty() && token == playbackGeneration.get()) {
                        playbackWaveform?.invoke(buildWaveformBars(pcm, pcm.size))
                        synchronized(trackLock) {
                            if (token == playbackGeneration.get() && !isRecording.get()) {
                                runCatching { ensureAudioTrack().write(pcm, 0, pcm.size, AudioTrack.WRITE_NON_BLOCKING) }
                            }
                        }
                    }
                    delay(4)
                }
            }
        }
    }

    private fun ensureAudioTrack(): AudioTrack {
        audioTrack?.let { if (it.state == AudioTrack.STATE_INITIALIZED) return it }
        val sampleRate = codec.sampleRate
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(codec.frameSamples * 4)

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()

        val track = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(format)
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                }
            }
            .build()
        track.setVolume(playbackVolume)
        track.play()
        audioTrack = track
        return track
    }

    fun release() {
        stopTransmit()
        resetPlayback()
        runCatching { codec.close() }
        synchronized(trackLock) {
            runCatching {
                audioTrack?.stop()
                audioTrack?.release()
            }
            audioTrack = null
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            }
            audioManager.mode = AudioManager.MODE_NORMAL
        }
    }

    private fun buildWaveformBars(pcm: ShortArray, count: Int, bars: Int = 32): List<Float> {
        if (count <= 0) return List(bars) { 0.04f }
        val step = (count / bars).coerceAtLeast(1)
        return List(bars) { idx ->
            val start = (idx * step).coerceAtMost(count - 1)
            val end = (start + step).coerceAtMost(count)
            var peak = 0
            for (i in start until end) {
                val v = abs(pcm[i].toInt())
                if (v > peak) peak = v
            }
            ((peak / 32768f) * 2.4f).coerceIn(0.05f, 1.0f)
        }
    }
}

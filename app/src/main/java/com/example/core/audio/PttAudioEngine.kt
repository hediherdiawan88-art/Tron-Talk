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
import com.example.domain.AudioOutputMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Low-latency half-duplex AudioRecord / AudioTrack engine.
 * Strictly opens/starts the microphone only while PTT is actively transmitting,
 * and never records or writes audio to disk.
 */
class PttAudioEngine(
    context: Context,
    private val codec: AudioCodec = ImaAdpcmCodec(),
) {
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
        if (isRecording.getAndSet(true)) return
        recordJob = scope.launch {
            val sampleRate = codec.sampleRate
            val frameSamples = codec.frameSamples
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(frameSamples * 4)

            val recorder = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2,
                )
            }.getOrNull()

            if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                isRecording.set(false)
                onError("Mikrofon tidak dapat diinisialisasi.")
                return@launch
            }

            audioRecord = recorder
            attachAudioEffects(recorder.audioSessionId)

            val pcm = ShortArray(frameSamples)
            try {
                recorder.startRecording()
                while (isActive && isRecording.get()) {
                    var readTotal = 0
                    while (readTotal < frameSamples && isActive && isRecording.get()) {
                        val read = recorder.read(pcm, readTotal, frameSamples - readTotal)
                        if (read <= 0) break
                        readTotal += read
                    }
                    if (readTotal <= 0) continue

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
                    val encoded = codec.encode(if (readTotal == frameSamples) pcm else pcm.copyOf(readTotal))
                    if (encoded.isNotEmpty()) {
                        onEncodedFrame(encoded)
                    }
                }
            } catch (e: Exception) {
                onError("Gangguan mikrofon: ${e.message ?: "error"}")
            } finally {
                releaseRecorderOnly()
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
        isRecording.set(false)
        recordJob?.cancel()
        recordJob = null
        releaseRecorderOnly()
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

    fun playEncodedFrame(encoded: ByteArray, onWaveform: (List<Float>) -> Unit) {
        val pcm = codec.decode(encoded)
        if (pcm.isEmpty()) return
        onWaveform(buildWaveformBars(pcm, pcm.size))
        synchronized(trackLock) {
            val track = ensureAudioTrack()
            runCatching {
                track.write(pcm, 0, pcm.size, AudioTrack.WRITE_NON_BLOCKING)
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

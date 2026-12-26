package com.example.core.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/**
 * Generates original short radio cues (PTT chirp, roger beep, channel busy buzz,
 * pager call alert, dial click, disconnect tone) via AudioTrack without bundled MP3s.
 */
class RadioToneSynthesizer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sampleRate = 24000

    private data class ToneStep(val freqHz: Double, val durationMs: Int, val gain: Double = 0.45)

    fun playPttStart(volume: Float) = playSequence(
        listOf(
            ToneStep(980.0, 26, 0.35),
            ToneStep(0.0, 14, 0.0),
            ToneStep(1480.0, 34, 0.4),
        ),
        volume,
    )

    fun playRogerBeep(volume: Float) = playSequence(
        listOf(
            ToneStep(1320.0, 38, 0.36),
            ToneStep(0.0, 18, 0.0),
            ToneStep(1760.0, 34, 0.32),
            ToneStep(0.0, 16, 0.0),
            ToneStep(1046.0, 62, 0.38),
        ),
        volume,
    )

    fun playChannelBusy(volume: Float) = playSequence(
        listOf(
            ToneStep(340.0, 80, 0.42),
            ToneStep(0.0, 45, 0.0),
            ToneStep(290.0, 95, 0.42),
        ),
        volume,
    )

    fun playCallAlert(volume: Float) = playSequence(
        listOf(
            ToneStep(1180.0, 95, 0.48),
            ToneStep(1560.0, 95, 0.48),
            ToneStep(0.0, 50, 0.0),
            ToneStep(1180.0, 95, 0.48),
            ToneStep(1560.0, 120, 0.48),
        ),
        volume,
    )

    fun playChannelClick(volume: Float) = playSequence(
        listOf(ToneStep(1850.0, 14, 0.2)),
        volume,
    )

    fun playDisconnectAlert(volume: Float) = playSequence(
        listOf(
            ToneStep(620.0, 110, 0.42),
            ToneStep(0.0, 30, 0.0),
            ToneStep(420.0, 150, 0.42),
        ),
        volume,
    )

    private fun playSequence(steps: List<ToneStep>, volume: Float) {
        if (volume <= 0.01f) return
        scope.launch {
            runCatching {
                val totalSamples = steps.sumOf { (sampleRate * it.durationMs) / 1000 }
                if (totalSamples <= 0) return@launch
                val pcm = ShortArray(totalSamples)
                var cursor = 0
                for (step in steps) {
                    val count = (sampleRate * step.durationMs) / 1000
                    val fade = (count / 6).coerceAtLeast(1).coerceAtMost(96)
                    for (i in 0 until count) {
                        val value = if (step.freqHz <= 0.0) {
                            0.0
                        } else {
                            val env = when {
                                i < fade -> i.toDouble() / fade
                                i > count - fade -> (count - i).toDouble() / fade
                                else -> 1.0
                            }
                            sin(2.0 * PI * step.freqHz * i / sampleRate) * step.gain * env * volume.coerceIn(0f, 1f)
                        }
                        if (cursor < pcm.size) {
                            pcm[cursor++] = (value * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
                        }
                    }
                }

                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                val format = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()

                val track = AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(pcm.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()

                track.write(pcm, 0, pcm.size)
                track.play()
                val waitMs = steps.sumOf { it.durationMs.toLong() } + 80L
                kotlinx.coroutines.delay(waitMs)
                track.stop()
                track.release()
            }
        }
    }
}

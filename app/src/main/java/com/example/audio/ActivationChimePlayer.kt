package com.example.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Synthesizes a clean, futuristic two-note harmonic activation chime using AudioTrack
 * whenever the "Hey Bixby" wake phrase is detected locally.
 */
object ActivationChimePlayer {
    private const val TAG = "ActivationChime"
    private const val SAMPLE_RATE = 24_000
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun play() {
        scope.launch {
            var track: AudioTrack? = null
            try {
                val durationMs = 240
                val sampleCount = SAMPLE_RATE * durationMs / 1000
                val samples = ShortArray(sampleCount)
                val half = sampleCount / 2

                for (i in 0 until sampleCount) {
                    val t = i.toDouble() / SAMPLE_RATE
                    val freq = if (i < half) 880.0 else 1318.51 // A5 -> E6 futuristic chime
                    val localProgress = if (i < half) {
                        i.toDouble() / half
                    } else {
                        (i - half).toDouble() / (sampleCount - half)
                    }
                    // Smooth attack and exponential decay envelope
                    val attack = (localProgress * 12.0).coerceAtMost(1.0)
                    val decay = exp(-localProgress * 4.0)
                    val fundamental = sin(2.0 * PI * freq * t)
                    val overtone = 0.28 * sin(2.0 * PI * (freq * 1.5) * t)
                    val value = (fundamental + overtone) * attack * decay * 0.35
                    samples[i] = (value * Short.MAX_VALUE).toInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }

                val bufferBytes = samples.size * 2
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bufferBytes)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()

                track.write(samples, 0, samples.size)
                track.play()
                kotlinx.coroutines.delay(durationMs.toLong() + 60L)
            } catch (e: Exception) {
                Log.w(TAG, "Unable to play activation chime", e)
            } finally {
                runCatching {
                    track?.stop()
                    track?.release()
                }
            }
        }
    }
}

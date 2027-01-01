// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

enum class WakeCue {
    WAKE,
    SEND,
    CANCEL,
    ERROR,
    COMPLETE
}

/** Short, locally synthesized cues. No network, no bundled audio files. */
internal class WakeWordCuePlayer {
    private val closed = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "droidance-wake-cue").apply { isDaemon = true }
    }

    fun play(cue: WakeCue): Long {
        if (closed.get()) return 0L
        val samples = synthesize(cue)
        val durationMs = samples.size * 1000L / SAMPLE_RATE
        executor.execute {
            if (!closed.get()) playBlocking(samples, cue, durationMs)
        }
        return durationMs
    }

    fun shutdown() {
        closed.set(true)
        executor.shutdownNow()
    }

    private fun playBlocking(samples: ShortArray, cue: WakeCue, durationMs: Long) {
        var track: AudioTrack? = null
        var played = false
        try {
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build()
                )
                .setBufferSizeInBytes(samples.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            if (track.state == AudioTrack.STATE_INITIALIZED) {
                val written = track.write(samples, 0, samples.size)
                if (written > 0) {
                    track.play()
                    played = true
                    Thread.sleep(durationMs + 70L)
                }
            }
        } catch (_: Throwable) {
            played = false
        } finally {
            runCatching { track?.stop() }
            runCatching { track?.release() }
        }
        if (!played && !closed.get()) playFallbackTone(cue)
    }

    private fun playFallbackTone(cue: WakeCue) {
        val main = Handler(Looper.getMainLooper())
        main.post {
            var generator: ToneGenerator? = null
            try {
                generator = ToneGenerator(AudioManager.STREAM_MUSIC, 68)
                val tone = when (cue) {
                    WakeCue.WAKE -> ToneGenerator.TONE_PROP_ACK
                    WakeCue.ERROR -> ToneGenerator.TONE_PROP_BEEP2
                    WakeCue.CANCEL -> ToneGenerator.TONE_PROP_BEEP
                    WakeCue.SEND, WakeCue.COMPLETE -> ToneGenerator.TONE_PROP_PROMPT
                }
                generator.startTone(tone, 170)
                main.postDelayed({ runCatching { generator?.release() } }, 260L)
            } catch (_: Throwable) {
                runCatching { generator?.release() }
                // The haptic cue remains available even when audio playback is unavailable.
            }
        }
    }

    private data class Note(
        val frequencyHz: Double,
        val durationMs: Int,
        val amplitude: Double,
        val gapBeforeMs: Int = 0
    )

    private fun synthesize(cue: WakeCue): ShortArray {
        val notes = when (cue) {
            WakeCue.WAKE -> listOf(
                Note(740.0, 85, 0.24),
                Note(988.0, 140, 0.27, gapBeforeMs = 22)
            )
            WakeCue.SEND -> listOf(
                Note(880.0, 65, 0.20),
                Note(1175.0, 85, 0.20, gapBeforeMs = 18)
            )
            WakeCue.CANCEL -> listOf(
                Note(540.0, 80, 0.20),
                Note(400.0, 115, 0.18, gapBeforeMs = 20)
            )
            WakeCue.ERROR -> listOf(
                Note(340.0, 95, 0.24),
                Note(300.0, 130, 0.22, gapBeforeMs = 70)
            )
            WakeCue.COMPLETE -> listOf(
                Note(1046.0, 80, 0.17),
                Note(1318.0, 90, 0.14, gapBeforeMs = 18)
            )
        }
        val out = ShortArray(notes.sumOf { it.gapBeforeMs + it.durationMs + 8 }.let { SAMPLE_RATE * it / 1000 })
        var cursor = 0
        for (note in notes) {
            cursor += SAMPLE_RATE * note.gapBeforeMs / 1000
            val count = SAMPLE_RATE * note.durationMs / 1000
            val attack = min(190, count / 3)
            val release = min(420, count / 2)
            for (index in 0 until count) {
                val envelope = min(
                    min(index.toDouble() / attack.coerceAtLeast(1), (count - 1 - index).toDouble() / release.coerceAtLeast(1)),
                    1.0
                ).coerceIn(0.0, 1.0)
                val phase = 2.0 * PI * note.frequencyHz * index / SAMPLE_RATE
                val fundamental = sin(phase)
                val harmonic = sin(phase * 2.0) * 0.12
                val sample = (fundamental + harmonic) * note.amplitude * envelope
                if (cursor + index < out.size) {
                    out[cursor + index] = (sample * Short.MAX_VALUE)
                        .toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
            }
            cursor += count
        }
        return out
    }

    companion object {
        private const val SAMPLE_RATE = 24_000
    }
}

internal object WakeWordHaptics {
    fun vibrate(context: Context, cue: WakeCue) {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        } ?: return
        val effect = when (cue) {
            WakeCue.WAKE -> VibrationEffect.createWaveform(
                longArrayOf(0L, 28L, 46L, 34L),
                intArrayOf(0, 215, 0, 255),
                -1
            )
            WakeCue.ERROR -> VibrationEffect.createWaveform(
                longArrayOf(0L, 55L, 70L, 55L),
                intArrayOf(0, 225, 0, 225),
                -1
            )
            WakeCue.CANCEL -> VibrationEffect.createOneShot(28L, 120)
            WakeCue.SEND, WakeCue.COMPLETE -> VibrationEffect.createOneShot(20L, 110)
        }
        runCatching { vibrator.vibrate(effect) }
    }
}

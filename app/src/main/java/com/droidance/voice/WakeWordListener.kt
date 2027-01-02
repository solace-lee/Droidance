// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.k2fsa.sherpa.onnx.KeywordSpotter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Captures microphone frames with one keyword spotter until a keyword matches, [shouldContinue]
 * turns false, or the calling coroutine is cancelled (for example by withTimeoutOrNull).
 * The AudioRecord and stream are always released in finally.
 */
internal suspend fun listenForKeyword(
    context: Context,
    spotter: KeywordSpotter,
    shouldContinue: () -> Boolean = { true }
): String? = withContext(Dispatchers.IO) {
    check(
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    ) { "Microphone permission is missing" }
    val minimum = AudioRecord.getMinBufferSize(
        WAKE_WORD_SAMPLE_RATE,
        AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT
    )
    check(minimum > 0) { "Wake word audio buffer unavailable" }
    val chunkBytes = WAKE_WORD_SAMPLE_RATE / 10 * 2
    val record = AudioRecord(
        MediaRecorder.AudioSource.VOICE_RECOGNITION,
        WAKE_WORD_SAMPLE_RATE,
        AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT,
        maxOf(minimum, chunkBytes * 4)
    )
    val stream = spotter.createStream()
    try {
        check(record.state == AudioRecord.STATE_INITIALIZED) { "Wake word microphone unavailable" }
        record.startRecording()
        check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
            "Wake word microphone did not start"
        }
        val buffer = ShortArray(WAKE_WORD_SAMPLE_RATE / 10)
        while (currentCoroutineContext().isActive) {
            if (!shouldContinue()) return@withContext null
            val count = record.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
            check(count > 0) { "Wake word microphone read failed" }
            val samples = FloatArray(count) { buffer[it] / 32768f }
            stream.acceptWaveform(samples, WAKE_WORD_SAMPLE_RATE)
            while (spotter.isReady(stream)) {
                spotter.decode(stream)
                val keyword = spotter.getResult(stream).keyword.trim().removePrefix("@")
                if (keyword.isNotBlank()) {
                    spotter.reset(stream)
                    return@withContext keyword
                }
            }
        }
        null
    } finally {
        runCatching { stream.release() }
        runCatching { record.stop() }
        runCatching { record.release() }
    }
}

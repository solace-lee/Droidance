// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File

internal const val WAKE_WORD_SAMPLE_RATE = 16_000

/** Spoken control phrases active only while an agent task is executing. */
internal val WAKE_INTERRUPT_PHRASES = listOf(
    "停止任务",
    "取消任务",
    "停止操作",
    "取消操作",
    "停下"
)

/** Bundled sherpa-onnx Chinese+English keyword spotter resources. */
internal object WakeWordModelFiles {
    const val ENCODER = "encoder-epoch-13-avg-2-chunk-8-left-64.int8.onnx"
    const val DECODER = "decoder-epoch-13-avg-2-chunk-8-left-64.onnx"
    const val JOINER = "joiner-epoch-13-avg-2-chunk-8-left-64.int8.onnx"
    const val TOKENS = "tokens.txt"
    const val ENGLISH_PHONES = "en.phone"

    private const val ASSET_DIR = "wake-word/zh-en-3m"
    private const val VERSION = "zh-en-3m-chunk8-2025-12-20-v1"
    private const val READY_FILE = ".ready"
    private val files = listOf(ENCODER, DECODER, JOINER, TOKENS, ENGLISH_PHONES)

    @Volatile
    private var cachedTokenizer: WakeWordTokenizer? = null

    @Synchronized
    fun prepare(context: Context): File {
        val app = context.applicationContext
        val directory = File(app.noBackupFilesDir, "wake-word/zh-en-3m")
        val marker = File(directory, READY_FILE)
        if (marker.isFile && runCatching { marker.readText() }.getOrNull() == VERSION &&
            files.all { File(directory, it).isFile && File(directory, it).length() > 0L }
        ) {
            return directory
        }
        check(directory.mkdirs() || directory.isDirectory) { "Wake word model directory is unavailable" }
        for (name in files) {
            val target = File(directory, name)
            val temporary = File(directory, "$name.tmp")
            app.assets.open("$ASSET_DIR/$name").use { input ->
                temporary.outputStream().buffered().use { output ->
                    input.copyTo(output, 64 * 1024)
                }
            }
            if (target.exists() && !target.delete()) {
                temporary.delete()
                error("Cannot replace wake word model file")
            }
            if (!temporary.renameTo(target)) {
                temporary.copyTo(target, overwrite = true)
                temporary.delete()
            }
        }
        val temporaryMarker = File(directory, "$READY_FILE.tmp")
        temporaryMarker.writeText(VERSION)
        if (marker.exists()) marker.delete()
        if (!temporaryMarker.renameTo(marker)) {
            temporaryMarker.copyTo(marker, overwrite = true)
            temporaryMarker.delete()
        }
        cachedTokenizer = null
        return directory
    }

    @Synchronized
    fun tokenizer(context: Context): WakeWordTokenizer {
        val directory = prepare(context)
        return cachedTokenizer ?: WakeWordTokenizer.fromFiles(
            tokensFile = File(directory, TOKENS),
            englishPhoneFile = File(directory, ENGLISH_PHONES)
        ).also { cachedTokenizer = it }
    }

    fun encode(context: Context, phrase: String): String = tokenizer(context).encode(phrase)

    fun writeKeywords(context: Context, phrases: List<String>): File =
        writeKeywordFile(context, "keywords.txt", phrases)

    fun writeKeywords(context: Context, phrase: String): File =
        writeKeywords(context, listOf(phrase))

    fun writeCalibrationKeywords(context: Context, phrase: String): File =
        writeKeywordFile(context, "keywords_calibration.txt", listOf(phrase))

    fun writeInterruptKeywords(context: Context): File =
        writeKeywordFile(context, "keywords_interrupt.txt", WAKE_INTERRUPT_PHRASES)

    private fun writeKeywordFile(context: Context, fileName: String, phrases: List<String>): File {
        val directory = prepare(context)
        val lines = phrases
            .map(WakeWordSettings::normalizePhrase)
            .filter(String::isNotBlank)
            .distinct()
            .mapNotNull { phrase -> runCatching { encode(context, phrase) }.getOrNull() }
        require(lines.isNotEmpty()) { "No valid wake keywords" }
        val target = File(directory, fileName)
        val temporary = File(directory, "$fileName.tmp")
        temporary.writeText(lines.joinToString("\n") + "\n", Charsets.UTF_8)
        if (target.exists() && !target.delete()) error("Cannot replace wake word keywords")
        if (!temporary.renameTo(target)) {
            temporary.copyTo(target, overwrite = true)
            temporary.delete()
        }
        return target
    }

    fun file(context: Context, name: String): File = File(prepare(context), name)
}

internal fun openWakeWordSpotter(
    context: Context,
    threshold: Float,
    keywordsFile: File
): KeywordSpotter {
    val model = OnlineModelConfig(
        transducer = OnlineTransducerModelConfig(
            encoder = WakeWordModelFiles.file(context, WakeWordModelFiles.ENCODER).absolutePath,
            decoder = WakeWordModelFiles.file(context, WakeWordModelFiles.DECODER).absolutePath,
            joiner = WakeWordModelFiles.file(context, WakeWordModelFiles.JOINER).absolutePath
        ),
        tokens = WakeWordModelFiles.file(context, WakeWordModelFiles.TOKENS).absolutePath,
        numThreads = 1,
        provider = "cpu",
        modelType = "zipformer2"
    )
    val config = KeywordSpotterConfig(
        featConfig = FeatureConfig(sampleRate = WAKE_WORD_SAMPLE_RATE, featureDim = 80, dither = 0f),
        modelConfig = model,
        maxActivePaths = 4,
        keywordsFile = keywordsFile.absolutePath,
        keywordsScore = 1.5f,
        keywordsThreshold = threshold.coerceIn(0.10f, 0.40f),
        numTrailingBlanks = 1
    )
    return KeywordSpotter(config = config)
}

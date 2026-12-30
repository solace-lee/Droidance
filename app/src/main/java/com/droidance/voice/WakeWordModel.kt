// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.voice

import android.content.Context
import java.io.File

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

    fun writeKeywords(context: Context, phrase: String): File {
        val directory = prepare(context)
        val line = encode(context, phrase)
        val target = File(directory, "keywords.txt")
        val temporary = File(directory, "keywords.txt.tmp")
        temporary.writeText(line + "\n", Charsets.UTF_8)
        if (target.exists() && !target.delete()) error("Cannot replace wake word keywords")
        if (!temporary.renameTo(target)) {
            temporary.copyTo(target, overwrite = true)
            temporary.delete()
        }
        return target
    }

    fun file(context: Context, name: String): File = File(prepare(context), name)
}

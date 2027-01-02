// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.tools.observe

import android.graphics.BitmapFactory
import com.droidance.core.agent.tools.OcrTextRegion
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** Bundled on-device Chinese/Latin OCR. No image leaves the device for this step. */
@Singleton
class LocalOcrEngine @Inject constructor() {
    private val recognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    suspend fun recognize(
        pngBytes: ByteArray,
        screenWidth: Int,
        screenHeight: Int
    ): List<OcrTextRegion> {
        if (pngBytes.isEmpty()) return emptyList()
        return withContext(Dispatchers.Default) {
            val bitmap = runCatching { BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size) }.getOrNull()
                ?: return@withContext emptyList()
            try {
                val image = InputImage.fromBitmap(bitmap, 0)
                suspendCancellableCoroutine { continuation ->
                    recognizer.process(image)
                        .addOnSuccessListener { result ->
                            val regions = result.textBlocks.flatMap { it.lines }.mapNotNull { line ->
                                val box = line.boundingBox ?: return@mapNotNull null
                                val text = line.text.trim()
                                if (text.isBlank()) return@mapNotNull null
                                val width = screenWidth.coerceAtLeast(1)
                                val height = screenHeight.coerceAtLeast(1)
                                OcrTextRegion(
                                    text = text.take(180),
                                    left = box.left,
                                    top = box.top,
                                    right = box.right,
                                    bottom = box.bottom,
                                    normalizedX = (((box.left + box.right) / 2f) * 1000f / width)
                                        .roundToInt().coerceIn(0, 1000),
                                    normalizedY = (((box.top + box.bottom) / 2f) * 1000f / height)
                                        .roundToInt().coerceIn(0, 1000)
                                )
                            }
                            if (continuation.isActive) continuation.resume(regions)
                        }
                        .addOnFailureListener {
                            if (continuation.isActive) continuation.resume(emptyList())
                        }
                }
            } finally {
                bitmap.recycle()
            }
        }
    }
}

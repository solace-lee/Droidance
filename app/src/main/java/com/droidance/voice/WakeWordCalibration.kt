// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.voice

enum class WakeCalibrationPhase {
    PREPARING,
    PROMPT,
    LISTENING,
    QUIET,
    FINISHED,
    CANCELLED,
    ERROR
}

enum class WakeCalibrationAdvice {
    KEEP,
    RAISE_SMALL,
    RAISE_LARGE,
    LOWER_SMALL,
    MIXED
}

data class WakeCalibrationState(
    val active: Boolean = false,
    val phase: WakeCalibrationPhase = WakeCalibrationPhase.PREPARING,
    val phrase: String = "",
    val sensitivity: Float = WakeWordSettings.DEFAULT_SENSITIVITY,
    val trial: Int = 0,
    val totalTrials: Int = 5,
    val hits: Int = 0,
    val misses: Int = 0,
    val falseWakes: Int = 0,
    val lastDetected: Boolean? = null,
    val recommendedSensitivity: Float? = null,
    val advice: WakeCalibrationAdvice? = null,
    val errorMessage: String? = null
)

internal fun wakeCalibrationAdvice(
    sensitivity: Float,
    hits: Int,
    misses: Int,
    falseWakes: Int
): Pair<Float, WakeCalibrationAdvice> {
    val total = hits + misses
    val current = sensitivity.coerceIn(WakeWordSettings.MIN_SENSITIVITY, WakeWordSettings.MAX_SENSITIVITY)
    if (total <= 0) return current to WakeCalibrationAdvice.KEEP
    if (falseWakes > 0 && hits < total) {
        return current to WakeCalibrationAdvice.MIXED
    }
    if (falseWakes > 0) {
        return (current - 0.10f).coerceIn(
            WakeWordSettings.MIN_SENSITIVITY,
            WakeWordSettings.MAX_SENSITIVITY
        ) to WakeCalibrationAdvice.LOWER_SMALL
    }
    return when {
        hits * 2 < total -> (current + 0.20f).coerceIn(
            WakeWordSettings.MIN_SENSITIVITY,
            WakeWordSettings.MAX_SENSITIVITY
        ) to WakeCalibrationAdvice.RAISE_LARGE
        hits < total -> (current + 0.10f).coerceIn(
            WakeWordSettings.MIN_SENSITIVITY,
            WakeWordSettings.MAX_SENSITIVITY
        ) to WakeCalibrationAdvice.RAISE_SMALL
        else -> current to WakeCalibrationAdvice.KEEP
    }
}

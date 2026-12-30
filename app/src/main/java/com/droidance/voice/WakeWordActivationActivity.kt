// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.voice

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.droidance.MainActivity
import com.droidance.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Transparent foreground bridge used by the Quick Settings tile.
 *
 * Android 14+ rejects microphone foreground services started while the app is
 * in the background. The tile launches this visible activity first, then starts
 * the service while the app qualifies for microphone foreground access.
 */
class WakeWordActivationActivity : ComponentActivity() {
    private var attempted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) finish()
    }

    override fun onResume() {
        super.onResume()
        if (attempted) return
        attempted = true
        if (WakeWordService.running.value) {
            finish()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            openSettings()
            return
        }
        val settings = WakeWordSettingsStore.read(this)
        val saved = runCatching {
            WakeWordSettingsStore.save(this, settings.copy(enabled = true))
        }.isSuccess
        if (!saved) {
            Toast.makeText(this, R.string.wake_word_start_failed, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        WakeWordService.start(this)
        lifecycleScope.launch {
            val started = withTimeoutOrNull(2_500) {
                while (!WakeWordService.running.value) delay(40)
                true
            } ?: false
            if (!started) {
                Toast.makeText(
                    this@WakeWordActivationActivity,
                    R.string.wake_word_start_failed,
                    Toast.LENGTH_SHORT
                ).show()
            }
            finish()
        }
    }

    private fun openSettings() {
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
        )
        finish()
    }
}

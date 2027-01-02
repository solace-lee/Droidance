// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.agent

import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.droidance.DroidanceApp
import com.droidance.R
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One-tap emergency stop available from Quick Settings. */
@AndroidEntryPoint
class EmergencyStopTileService : TileService() {
    @Inject lateinit var tasks: ConversationTaskController

    override fun onStartListening() {
        super.onStartListening()
        refresh()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun(::stopAll) else stopAll()
    }

    private fun stopAll() {
        val appContext = applicationContext
        val client = (application as DroidanceApp).runtimeProcessClient
        val queued = tasks.activeTasks.value.keys.toList()
        queued.forEach { conversationId ->
            runCatching { tasks.stop(conversationId, "quick_settings_stop") }
        }
        CoroutineScope(Dispatchers.IO).launch {
            val stopped = runCatching {
                client.command(
                    "emergencyStop",
                    Bundle().apply { putString("origin", "quick_settings_stop") }
                ).getBoolean("result")
            }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                Toast.makeText(
                    appContext,
                    appContext.getString(
                        if (stopped) R.string.emergency_stop_done
                        else R.string.emergency_stop_failed
                    ),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun refresh() {
        qsTile?.apply {
            label = getString(R.string.emergency_stop_tile_label)
            icon = Icon.createWithResource(this@EmergencyStopTileService, R.drawable.ic_overlay_stop)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = getString(R.string.emergency_stop_tile_subtitle)
            }
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }
}

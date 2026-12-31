// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.automation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.droidance.core.agent.di.ApplicationScope
import com.droidance.runtime.RuntimeProcessClient
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@AndroidEntryPoint
class ProactiveEventReceiver : BroadcastReceiver() {
    @Inject lateinit var runtimeClient: RuntimeProcessClient
    @Inject @ApplicationScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        val event = when (intent.action) {
            Intent.ACTION_POWER_CONNECTED -> ProactiveTriggerType.CHARGING_CONNECTED.name
            Intent.ACTION_POWER_DISCONNECTED -> ProactiveTriggerType.CHARGING_DISCONNECTED.name
            else -> return
        }
        val pending = goAsync()
        scope.launch(Dispatchers.IO) {
            try {
                runCatching {
                    runtimeClient.command(
                        "proactiveExternalEvent",
                        Bundle().apply { putString("event", event) }
                    )
                }
            } finally {
                pending.finish()
            }
        }
    }
}


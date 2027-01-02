// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.automation

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import androidx.core.content.ContextCompat
import com.droidance.core.agent.di.ApplicationScope
import com.droidance.runtime.RuntimeProcessClient
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@AndroidEntryPoint
class ProactiveEventReceiver : BroadcastReceiver() {
    @Inject lateinit var runtimeClient: RuntimeProcessClient
    @Inject @ApplicationScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        val events = buildEvents(context, intent)
        if (events.isEmpty()) return
        val pending = goAsync()
        scope.launch(Dispatchers.IO) {
            try {
                events.forEach { event ->
                    runCatching {
                        runtimeClient.command(
                            "proactiveExternalEvent",
                            Bundle().apply {
                                putString("event", event.type.name)
                                putString("event_json", Json.encodeToString(event))
                            }
                        )
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    private fun buildEvents(context: Context, intent: Intent): List<ProactiveEvent> {
        val now = System.currentTimeMillis()
        return when (intent.action) {
            Intent.ACTION_POWER_CONNECTED -> listOf(
                ProactiveEvent(
                    ProactiveTriggerType.CHARGING_CONNECTED,
                    "system:power",
                    title = "Charger connected",
                    occurredAtMs = now
                )
            )
            Intent.ACTION_POWER_DISCONNECTED -> listOf(
                ProactiveEvent(
                    ProactiveTriggerType.CHARGING_DISCONNECTED,
                    "system:power",
                    title = "Charger disconnected",
                    occurredAtMs = now
                )
            )
            ACTION_WIFI -> {
                val connected = intent.getBooleanExtra(EXTRA_CONNECTED, false)
                listOf(
                    ProactiveEvent(
                        type = if (connected) {
                            ProactiveTriggerType.WIFI_CONNECTED
                        } else {
                            ProactiveTriggerType.WIFI_DISCONNECTED
                        },
                        source = "system:wifi",
                        networkName = intent.getStringExtra(EXTRA_NETWORK_NAME).orEmpty(),
                        title = if (connected) "WiFi connected" else "WiFi disconnected",
                        fingerprint = "wifi:$connected",
                        occurredAtMs = now
                    )
                )
            }
            BluetoothDevice.ACTION_ACL_CONNECTED,
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                @Suppress("DEPRECATION")
                val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                } else {
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                }
                val deviceName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    ""
                } else {
                    runCatching { device?.name }.getOrNull().orEmpty()
                }
                val deviceAddress = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    ""
                } else {
                    runCatching { device?.address }.getOrNull().orEmpty()
                }
                val connected = intent.action == BluetoothDevice.ACTION_ACL_CONNECTED
                listOf(
                    ProactiveEvent(
                        type = if (connected) {
                            ProactiveTriggerType.BLUETOOTH_CONNECTED
                        } else {
                            ProactiveTriggerType.BLUETOOTH_DISCONNECTED
                        },
                        source = "system:bluetooth",
                        title = if (connected) "Bluetooth connected" else "Bluetooth disconnected",
                        deviceName = deviceName,
                        fingerprint = "bluetooth:$connected:$deviceAddress",
                        occurredAtMs = now
                    )
                )
            }
            Intent.ACTION_BATTERY_LOW -> listOf(
                ProactiveEvent(
                    ProactiveTriggerType.BATTERY_LOW,
                    "system:battery",
                    title = "Battery low",
                    batteryPercent = currentBatteryPercent(context, intent),
                    occurredAtMs = now
                )
            )
            Intent.ACTION_BATTERY_CHANGED -> {
                val percent = batteryPercent(intent)
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
                val changed = mutableListOf<ProactiveEvent>()
                if (percent >= 100 && charging) {
                    changed +=
                        ProactiveEvent(
                            ProactiveTriggerType.BATTERY_CHARGED,
                            "system:battery",
                            title = "Battery charged",
                            batteryPercent = percent,
                            occurredAtMs = now
                        )
                }
                if (percent in 0..99 && !charging) {
                    changed += ProactiveEvent(
                        ProactiveTriggerType.BATTERY_LOW,
                        "system:battery",
                        title = "Battery level $percent%",
                        batteryPercent = percent,
                        occurredAtMs = now
                    )
                }
                changed
            }
            ACTION_APP_FOREGROUND -> {
                val pkg = intent.getStringExtra(EXTRA_PACKAGE_NAME).orEmpty()
                if (pkg.isBlank() || pkg == context.packageName) emptyList() else listOf(
                    ProactiveEvent(
                        ProactiveTriggerType.APP_FOREGROUND,
                        "system:foreground",
                        title = "App in foreground",
                        packageName = pkg,
                        fingerprint = "app:$pkg",
                        occurredAtMs = now
                    )
                )
            }
            ACTION_NOTIFICATION -> {
                val pkg = intent.getStringExtra(EXTRA_PACKAGE_NAME).orEmpty()
                val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
                val content = intent.getStringExtra(EXTRA_CONTENT).orEmpty()
                val key = intent.getStringExtra(EXTRA_KEY).orEmpty()
                if (pkg.isBlank() || (title.isBlank() && content.isBlank())) emptyList() else listOf(
                    ProactiveEvent(
                        ProactiveTriggerType.NOTIFICATION,
                        "notification:$pkg",
                        title = title,
                        content = content,
                        packageName = pkg,
                        fingerprint = "notification:$pkg:$key:${intent.getLongExtra(EXTRA_TIMESTAMP, now)}",
                        occurredAtMs = intent.getLongExtra(EXTRA_TIMESTAMP, now)
                    )
                )
            }
            else -> emptyList()
        }
    }

    private fun batteryPercent(intent: Intent): Int {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level < 0 || scale <= 0) return -1
        return (level * 100 / scale).coerceIn(0, 100)
    }

    private fun currentBatteryPercent(context: Context, fallback: Intent): Int {
        val direct = batteryPercent(fallback)
        if (direct >= 0) return direct
        val sticky = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull() ?: return -1
        return batteryPercent(sticky)
    }

    companion object {
        const val ACTION_WIFI = "com.droidance.proactive.WIFI"
        const val ACTION_APP_FOREGROUND = "com.droidance.proactive.APP_FOREGROUND"
        const val ACTION_NOTIFICATION = "com.droidance.proactive.NOTIFICATION"

        const val EXTRA_CONNECTED = "connected"
        const val EXTRA_NETWORK_NAME = "network_name"
        const val EXTRA_PACKAGE_NAME = "package_name"
        const val EXTRA_TITLE = "title"
        const val EXTRA_CONTENT = "content"
        const val EXTRA_KEY = "key"
        const val EXTRA_TIMESTAMP = "timestamp"
    }
}

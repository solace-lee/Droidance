// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.agent

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import com.droidance.core.agent.ports.NetworkRecoveryPort
import kotlinx.coroutines.delay

/** Observes the OS default-network state while a failed model request waits to retry. */
class AndroidNetworkRecoveryPort(context: Context) : NetworkRecoveryPort {
    private val connectivityManager =
        context.applicationContext.getSystemService(ConnectivityManager::class.java)

    override fun isAvailable(requireValidatedInternet: Boolean): Boolean {
        val manager = connectivityManager ?: return true
        return try {
            val networks = manager.activeNetwork ?: return false
            val capabilities = manager.getNetworkCapabilities(networks) ?: return false
            usable(capabilities, requireValidatedInternet)
        } catch (_: SecurityException) {
            // Permission is declared by the app; if an OEM denies it, let the request attempt proceed.
            true
        } catch (_: RuntimeException) {
            true
        }
    }

    override suspend fun awaitAvailable(timeoutMs: Long, requireValidatedInternet: Boolean): Boolean {
        if (timeoutMs <= 0L) return isAvailable(requireValidatedInternet)
        if (isAvailable(requireValidatedInternet)) return true
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0L) return isAvailable(requireValidatedInternet)
            delay(minOf(remaining, NETWORK_POLL_INTERVAL_MS))
            if (isAvailable(requireValidatedInternet)) return true
        }
    }

    private fun usable(capabilities: NetworkCapabilities, requireValidatedInternet: Boolean): Boolean {
        if (requireValidatedInternet) {
            return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    private companion object {
        const val NETWORK_POLL_INTERVAL_MS = 500L
    }
}

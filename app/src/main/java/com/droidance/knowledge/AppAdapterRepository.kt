// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.knowledge

import android.content.Context
import android.content.pm.PackageManager
import com.droidance.core.knowledge.device.AppAdapterMatch
import com.droidance.core.knowledge.device.AppAdapterRegistry
import com.droidance.core.knowledge.device.BuiltInAppAdapters
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AppAdapterRepository @Inject constructor(
    @ApplicationContext private val context: Context
) {
    fun list(): List<AppAdapterMatch> = BuiltInAppAdapters.all.map { adapter ->
        val pkg = adapter.packageNames.first()
        val version = installedVersion(pkg)
        AppAdapterRegistry.resolve(pkg, version, installedPackages = setOf(pkg)).firstOrNull()
            ?: AppAdapterMatch(adapter, pkg, version, com.droidance.core.knowledge.device.AppAdapterFreshness.UNKNOWN, null, 1)
    }

    fun resolve(packageName: String? = null, query: String = ""): List<AppAdapterMatch> {
        val cleanPackage = packageName?.trim()?.takeIf(String::isNotBlank)
        val version = cleanPackage?.let(::installedVersion)
        return AppAdapterRegistry.resolve(cleanPackage, version, query)
            .map { match -> match.copy(installedVersion = match.installedVersion ?: installedVersion(match.packageName)) }
    }

    fun promptContext(query: String, maxChars: Int = 1_200): String {
        if (query.isBlank()) return ""
        val matches = resolve(query = query).take(1)
        val match = matches.firstOrNull() ?: return ""
        return AppAdapterRegistry.render(match).take(maxChars.coerceAtLeast(256))
    }

    private fun installedVersion(packageName: String): String? = runCatching {
        context.packageManager.getPackageInfo(packageName, 0).versionName
    }.getOrNull()
}

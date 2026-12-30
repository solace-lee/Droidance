// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.coding

import android.content.Context
import com.droidance.core.agent.coding.PersistentCodingWorkspace
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CodingWorkspaceService @Inject constructor(
    @ApplicationContext context: Context
) {
    val workspace = PersistentCodingWorkspace(File(context.filesDir, "coding"))
}

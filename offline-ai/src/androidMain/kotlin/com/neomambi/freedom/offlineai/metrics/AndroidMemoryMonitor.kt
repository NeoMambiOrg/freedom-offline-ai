// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.metrics

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import com.neomambi.freedom.offlineai.metrics.MemoryMonitor
import com.neomambi.freedom.offlineai.metrics.MemorySnapshot

/**
 * Device memory from [ActivityManager.MemoryInfo] and the app's own PSS.
 * [Debug.getPss] is cheap (a /proc read, unlike `getProcessMemoryInfo`, which
 * is rate-limited to once every few minutes on recent Android versions), and
 * it includes the native heap where LiteRT-LM keeps the model weights.
 */
class AndroidMemoryMonitor(context: Context) : MemoryMonitor {

    private val activityManager = context.getSystemService(ActivityManager::class.java)
    private val info = ActivityManager.MemoryInfo()

    override fun snapshot(): MemorySnapshot? = runCatching {
        val am = activityManager ?: return null
        synchronized(info) {
            am.getMemoryInfo(info)
            MemorySnapshot(
                appUsedBytes = Debug.getPss() * 1024L,
                deviceTotalBytes = info.totalMem,
                deviceAvailableBytes = info.availMem,
            )
        }
    }.getOrNull()
}

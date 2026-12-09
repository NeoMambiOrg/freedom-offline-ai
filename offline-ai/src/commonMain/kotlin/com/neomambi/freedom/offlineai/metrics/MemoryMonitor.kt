// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.metrics

/**
 * Memory of the app and the device at one moment, for the live metrics bar.
 * [appUsedBytes] is what the process has resident (Android PSS, iOS
 * `phys_footprint`, the figure jetsam uses); the device totals come from the OS.
 */
data class MemorySnapshot(
    val appUsedBytes: Long,
    val deviceTotalBytes: Long,
    val deviceAvailableBytes: Long,
) {
    /** Share of the device memory in use (0–100), or null when the total is unknown. */
    val deviceUsedPercent: Int?
        get() = if (deviceTotalBytes <= 0L) null
        else (((deviceTotalBytes - deviceAvailableBytes.coerceIn(0L, deviceTotalBytes)) * 100.0) / deviceTotalBytes)
            .let { kotlin.math.round(it).toInt() }
            .coerceIn(0, 100)
}

/** Reads [MemorySnapshot]s. Cheap enough to call about once a second; null when unavailable. */
interface MemoryMonitor {
    fun snapshot(): MemorySnapshot?
}

// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.metrics

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class IosMemoryMonitorTest {
    @Test
    fun readsPlausibleValues() {
        val snapshot = assertNotNull(IosMemoryMonitor().snapshot())
        assertTrue(snapshot.appUsedBytes > 0, "footprint ${snapshot.appUsedBytes}")
        assertTrue(snapshot.deviceTotalBytes > snapshot.appUsedBytes, "total ${snapshot.deviceTotalBytes}")
        assertTrue(snapshot.deviceAvailableBytes in 0..snapshot.deviceTotalBytes, "available ${snapshot.deviceAvailableBytes}")
        assertNotNull(snapshot.deviceUsedPercent)
    }
}

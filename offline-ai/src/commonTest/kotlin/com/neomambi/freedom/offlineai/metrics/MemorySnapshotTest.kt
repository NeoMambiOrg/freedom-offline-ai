// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.metrics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MemorySnapshotTest {
    @Test
    fun percentIsRoundedAndClamped() {
        assertEquals(75, MemorySnapshot(0, 8_000, 2_000).deviceUsedPercent)
        assertEquals(33, MemorySnapshot(0, 3_000, 2_010).deviceUsedPercent)
        assertEquals(100, MemorySnapshot(0, 1_000, -5).deviceUsedPercent)
        assertEquals(0, MemorySnapshot(0, 1_000, 5_000).deviceUsedPercent)
    }

    @Test
    fun unknownTotalHasNoPercent() {
        assertNull(MemorySnapshot(10, 0, 0).deviceUsedPercent)
    }
}

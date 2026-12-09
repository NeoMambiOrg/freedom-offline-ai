// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.download

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DownloadOutcomeTest {
    @Test
    fun userCancelWins() {
        assertEquals(DownloadOutcome.CANCELLED, DownloadOutcomes.classify(true, true, 100, 0))
    }

    @Test
    fun networkErrorWithBytesPauses() {
        assertEquals(DownloadOutcome.PAUSED, DownloadOutcomes.classify(false, true, 100, 0))
    }

    @Test
    fun networkErrorWithoutBytesOrTooManyResumesFails() {
        assertEquals(DownloadOutcome.FAILED, DownloadOutcomes.classify(false, true, 0, 0))
        assertEquals(
            DownloadOutcome.FAILED,
            DownloadOutcomes.classify(false, true, 100, DownloadOutcomes.MAX_NETWORK_RESUMES),
        )
        assertEquals(DownloadOutcome.FAILED, DownloadOutcomes.classify(false, false, 100, 0))
    }

    @Test
    fun throttleNeedsTimeAndProgress() {
        val t = ProgressThrottle(minIntervalMs = 250, minFraction = 0.01)
        assertTrue(t.shouldEmit(0, 0, 1000))
        assertFalse(t.shouldEmit(100, 50, 1000))   // too soon
        assertFalse(t.shouldEmit(300, 5, 1000))    // < 1 %
        assertTrue(t.shouldEmit(300, 20, 1000))
        assertTrue(t.shouldEmit(310, 1000, 1000))  // the end always passes
    }

    @Test
    fun throttleWithUnknownTotalOnlyLimitsRate() {
        val t = ProgressThrottle(minIntervalMs = 250)
        assertTrue(t.shouldEmit(0, 0, 0))
        assertFalse(t.shouldEmit(100, 1, 0))
        assertTrue(t.shouldEmit(260, 2, 0))
    }
}

// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.download

/** How a download that ended without a model is reported to the user and to analytics. */
enum class DownloadOutcome {
    /** The user stopped it: no notification, logged as a cancellation. */
    CANCELLED,

    /** A network problem with bytes left to resume: it goes on by itself once the network is back. */
    PAUSED,

    /** Anything else: the user has to retry. */
    FAILED,
}

object DownloadOutcomes {

    /** Automatic resumes after network errors before a download is reported as failed. */
    const val MAX_NETWORK_RESUMES = 8

    fun classify(
        cancelledByUser: Boolean,
        transientNetworkError: Boolean,
        partialBytes: Long,
        resumeAttempts: Int,
    ): DownloadOutcome = when {
        cancelledByUser -> DownloadOutcome.CANCELLED
        transientNetworkError && partialBytes > 0L && resumeAttempts < MAX_NETWORK_RESUMES -> DownloadOutcome.PAUSED
        else -> DownloadOutcome.FAILED
    }
}

/**
 * Lets through a progress update only every [minIntervalMs] and when it moved at
 * least [minFraction] of the total (or reached the end), so a running download
 * doesn't make every model list recompose several times a second.
 */
class ProgressThrottle(
    private val minIntervalMs: Long = 250L,
    private val minFraction: Double = 0.01,
) {
    private var lastMs = Long.MIN_VALUE
    private var lastBytes = -1L

    fun shouldEmit(nowMs: Long, bytes: Long, totalBytes: Long): Boolean {
        val first = lastBytes < 0L
        val finished = totalBytes > 0L && bytes >= totalBytes
        val elapsed = first || nowMs - lastMs >= minIntervalMs
        val moved = first || totalBytes <= 0L ||
            (bytes - lastBytes).toDouble() >= totalBytes * minFraction
        if (finished || (elapsed && moved)) {
            lastMs = nowMs
            lastBytes = bytes
            return true
        }
        return false
    }

    fun reset() {
        lastMs = Long.MIN_VALUE
        lastBytes = -1L
    }
}

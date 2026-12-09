// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.download

sealed interface DownloadStatus {
    val modelId: String

    data class Idle(override val modelId: String) : DownloadStatus
    data class Enqueued(override val modelId: String) : DownloadStatus
    data class Running(
        override val modelId: String,
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val rateBps: Long,
        val etaMs: Long,
        /**
         * The network dropped: the download waits for it and resumes by itself
         * from [bytesDownloaded]. Show it as paused, not as an error.
         */
        val isPaused: Boolean = false,
    ) : DownloadStatus
    data class Succeeded(override val modelId: String) : DownloadStatus
    data class Failed(override val modelId: String, val message: String?) : DownloadStatus
    data class Cancelled(override val modelId: String) : DownloadStatus
}

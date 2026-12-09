// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.download

/**
 * Background `URLSession` downloads, implemented in Swift
 * (`BackgroundDownloadBridge.swift`). Background sessions keep running while
 * the app is suspended or even terminated, so events for a download can
 * arrive in a later launch: that is why every event carries the [metadata]
 * string given to [start], and why the listener is global rather than
 * per-call.
 */
interface NativeDownloadBridge {
    fun setListener(listener: NativeDownloadListener)

    /** Starts (or resumes, when partial data was kept) the download of [modelId]. */
    fun start(modelId: String, url: String, authToken: String, metadata: String)

    /** Cancels keeping resume data, so a later [start] continues where it stopped. */
    fun cancel(modelId: String)

    /** Re-announces downloads still running from a previous launch via onProgress. */
    fun reportActiveDownloads()
}

interface NativeDownloadListener {
    fun onProgress(modelId: String, metadata: String, bytesDownloaded: Long, totalBytes: Long)

    /**
     * A network error interrupted the transfer; it was restarted from its resume
     * data and the background session continues it once the network is back.
     */
    fun onPaused(modelId: String, metadata: String, bytesDownloaded: Long, totalBytes: Long)

    /**
     * [filePath] is the downloaded file, already moved out of the session's
     * temporary location; null on failure. [httpStatus] is 0 when unknown.
     */
    fun onFinished(modelId: String, metadata: String, filePath: String?, httpStatus: Int, error: String?, cancelled: Boolean)
}

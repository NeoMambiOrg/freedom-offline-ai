// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.download

import com.neomambi.freedom.offlineai.model.ModelInfo
import kotlinx.coroutines.flow.Flow

/**
 * Downloads model files in the background, resuming after network drops.
 *
 * Implementations: `AndroidDownloadOrchestrator` (WorkManager) and
 * `IosDownloadOrchestrator` (background `URLSession` through a Swift bridge).
 */
interface DownloadOrchestrator {
    /** Starts or restarts the download of [request]. [authToken] is sent as a Bearer token when set. */
    fun enqueue(request: ModelDownloadRequest, authToken: String? = null)
    fun cancel(modelId: String)
    fun observe(modelId: String): Flow<DownloadStatus>
    fun observeAll(): Flow<Map<String, DownloadStatus>>
}

/**
 * Receives every model that finished downloading and passed validation, so the
 * app can register it (for example in its database). Called from a background
 * thread; the download is reported as succeeded only after this returns.
 */
fun interface DownloadedModelStore {
    suspend fun onModelDownloaded(model: ModelInfo)
}

/** Something that happened to a download, for analytics or logging. */
data class DownloadEvent(
    val type: Type,
    val modelId: String,
    val modelName: String? = null,
    /** Short machine-readable reason for [Type.PAUSED] and [Type.FAILED] (`http_404`, `sha256`, `network`…). */
    val reason: String? = null,
) {
    enum class Type { COMPLETED, PAUSED, CANCELLED, FAILED }
}

fun interface DownloadEventListener {
    fun onEvent(event: DownloadEvent)

    companion object {
        val None: DownloadEventListener = DownloadEventListener { }
    }
}

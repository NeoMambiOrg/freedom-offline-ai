// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC
//
// Portions of this file may be adapted from Google AI Edge Gallery
// (https://github.com/google-ai-edge/gallery), Copyright 2025-2026 Google LLC,
// licensed under the Apache License, Version 2.0. Modified by Neo Mambi, LLC:
// rewritten for Kotlin Multiplatform (Android and iOS). See NOTICE.

package com.neomambi.freedom.offlineai.download

internal object DownloadKeys {
    const val UNIQUE_PREFIX = "model_download_"
    const val WORK_TAG = "model_download"

    const val INPUT_MODEL_DTO_JSON = "model_dto_json"
    const val INPUT_DOWNLOAD_URL = "download_url"
    const val INPUT_AUTH_TOKEN = "auth_token"
    const val INPUT_TARGET_DIR = "target_dir"

    const val PROGRESS_MODEL_ID = "p_model_id"
    const val PROGRESS_BYTES_DOWNLOADED = "p_bytes_downloaded"
    const val PROGRESS_TOTAL_BYTES = "p_total_bytes"
    const val PROGRESS_RATE_BPS = "p_rate_bps"
    const val PROGRESS_ETA_MS = "p_eta_ms"

    const val OUTPUT_MODEL_ID = "out_model_id"
    const val OUTPUT_ERROR_MESSAGE = "out_error_message"

    const val NOTIFICATION_CHANNEL_ID = "model_download"

    const val TMP_FILE_SUFFIX = DownloadedModels.PARTIAL_FILE_SUFFIX

    fun uniqueWorkName(modelId: String) = UNIQUE_PREFIX + modelId

    private const val SIZE_TAG_PREFIX = "model_size:"
    private const val MODEL_ID_TAG_PREFIX = "model_id:"

    fun modelIdTag(modelId: String) = MODEL_ID_TAG_PREFIX + modelId

    /**
     * The model a download belongs to. WorkManager also tags every request
     * with the worker's class name, so the bare-id tag (kept for requests
     * enqueued by older versions) is only a fallback.
     */
    fun modelIdFromTags(tags: Set<String>): String? =
        tags.firstOrNull { it.startsWith(MODEL_ID_TAG_PREFIX) }?.removePrefix(MODEL_ID_TAG_PREFIX)
            ?: tags.firstOrNull {
                it != WORK_TAG && !it.startsWith("androidx.work.") && !isSizeTag(it) &&
                    it != DownloadWorker::class.java.name
            }

    /** Tag that carries the expected size, for showing a paused download's progress. */
    fun sizeTag(bytes: Long) = SIZE_TAG_PREFIX + bytes
    fun isSizeTag(tag: String) = tag.startsWith(SIZE_TAG_PREFIX)
    fun sizeFromTag(tag: String): Long? =
        if (isSizeTag(tag)) tag.removePrefix(SIZE_TAG_PREFIX).toLongOrNull() else null
}

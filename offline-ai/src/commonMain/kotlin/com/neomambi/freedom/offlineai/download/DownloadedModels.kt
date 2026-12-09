// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.download

import com.neomambi.freedom.offlineai.OfflineAi
import com.neomambi.freedom.offlineai.model.ModelInfo
import com.neomambi.freedom.offlineai.model.ModelSource

/** Shared by the platform downloaders so both persist and validate models the same way. */
object DownloadedModels {

    /**
     * Suffix of a partially downloaded file (`<fileName><suffix>`) kept next to
     * the final one so a download can resume. Safe to delete when no download runs.
     */
    const val PARTIAL_FILE_SUFFIX = ".gallerytmp"

    /** Bytes of the file head needed by [validate]. */
    const val SNIFF_BYTES = 256

    // Anything under 1 MB is too small to be a real LLM. The smallest model
    // in common catalogues is ~1.6 GB; even a future tiny model wouldn't
    // realistically fit under a megabyte.
    private const val MIN_REAL_MODEL_BYTES = 1L * 1024 * 1024

    /**
     * Returns null when the file looks like a plausible model binary, or a
     * human-readable reason when it's clearly an HTML page / LFS pointer /
     * suspiciously small file. When Hugging Face hands back an HTML 404 page
     * or a Git LFS pointer, saving it as `.litertlm` makes the engine fail
     * later with "Unsupported or unknown file format" — which is exactly the
     * failure that app stores report as "broken functionality" — so the
     * download is rejected up front instead.
     */
    fun validate(length: Long, head: ByteArray): String? {
        if (length < MIN_REAL_MODEL_BYTES) {
            return OfflineAi.strings.downloadTooSmall(length)
        }
        if (head.isEmpty()) return OfflineAi.strings.downloadEmpty
        val snippet = head.decodeToString(throwOnInvalidSequence = false).trimStart()
        val lower = snippet.lowercase()
        if (lower.startsWith("<!doctype") || lower.startsWith("<html") || lower.startsWith("<?xml")) {
            return OfflineAi.strings.downloadHtmlPage
        }
        if (snippet.startsWith("version https://git-lfs.github.com/spec/")) {
            return OfflineAi.strings.downloadLfsPointer
        }
        return null
    }

    fun toModelInfo(request: ModelDownloadRequest, localPath: String, sizeBytes: Long, createdAt: Long): ModelInfo = ModelInfo(
        id = request.id,
        name = request.name,
        version = request.version,
        fileName = request.fileName,
        localPath = localPath,
        sizeBytes = sizeBytes,
        source = ModelSource.DOWNLOAD,
        sha256 = request.sha256,
        backend = request.backend,
        maxNumTokens = request.maxNumTokens,
        sampler = request.sampler,
        supportImage = request.supportImage,
        supportAudio = request.supportAudio,
        description = request.description,
        license = request.license,
        createdAt = createdAt,
    )

    /** Joins a relative catalogue [url] to [base]; absolute URLs are returned unchanged. */
    fun resolveUrl(base: String, url: String): String {
        if (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)) return url
        return "${base.trim().trimEnd('/')}/${url.trim().trimStart('/')}"
    }
}

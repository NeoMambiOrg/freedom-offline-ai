// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.storage

interface StorageLocator {
    fun modelsBaseDir(): String
    fun importsBaseDir(): String
    fun attachmentsBaseDir(): String

    /**
     * Human-readable path for the active models directory, suitable for
     * showing in Settings so the user knows where their models live.
     *
     * - If [customDirUri] is null/blank → returns the absolute filesystem
     *   path of [modelsBaseDir].
     * - If set (SAF tree URI) → returns the decoded document id (e.g.
     *   `primary:Documents/MyModels`), since the raw `content://...` URI
     *   is opaque and not user-friendly.
     *
     * Falls back to [customDirUri] verbatim if decoding fails.
     */
    fun modelsDisplayPath(customDirUri: String?): String
}

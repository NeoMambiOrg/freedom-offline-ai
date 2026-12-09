// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.storage

import kotlinx.coroutines.flow.Flow

data class ImportProgress(
    val bytesCopied: Long,
    val totalBytes: Long,
    val done: Boolean,
    val resultPath: String? = null,
    val error: String? = null,
)

interface ModelImporter {
    fun importFromUri(uri: String, displayName: String): Flow<ImportProgress>
}

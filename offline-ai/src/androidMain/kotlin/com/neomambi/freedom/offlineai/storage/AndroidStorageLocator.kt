// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.storage

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.neomambi.freedom.offlineai.storage.StorageLocator
import java.io.File

class AndroidStorageLocator(private val context: Context) : StorageLocator {

    // Default download target — branded so it's easy to spot in file
    // managers (`Android/data/com.neomambi.iachat/files/nmiac_models`).
    // Models previously saved under the old `/models/` path keep working
    // because `ModelInfo.localPath` stores absolute paths, so the
    // `modelsBaseDir()` change only affects NEW downloads / imports.
    override fun modelsBaseDir(): String = ensureDir(File(externalRoot(), MODELS_DIR_NAME)).absolutePath
    override fun importsBaseDir(): String = ensureDir(File(externalRoot(), "imports")).absolutePath
    override fun attachmentsBaseDir(): String = ensureDir(File(context.filesDir, "attachments")).absolutePath

    override fun modelsDisplayPath(customDirUri: String?): String {
        if (customDirUri.isNullOrBlank()) return modelsBaseDir()
        return runCatching {
            val tree = Uri.parse(customDirUri)
            // `getTreeDocumentId` returns e.g. "primary:Documents/MyModels".
            // Much more readable than the raw URI which is URL-encoded.
            DocumentsContract.getTreeDocumentId(tree)
        }.getOrElse { customDirUri }
    }

    private fun externalRoot(): File =
        context.getExternalFilesDir(null) ?: context.filesDir

    private fun ensureDir(dir: File): File {
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    companion object {
        const val MODELS_DIR_NAME = "nmiac_models"
    }
}

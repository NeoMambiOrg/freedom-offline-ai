// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.storage

import com.neomambi.freedom.offlineai.storage.StorageLocator
import com.neomambi.freedom.offlineai.platform.IosFiles

/**
 * Models live under Documents so they show up in the Files app ("En mi
 * iPhone › IA Chat"), mirroring the user-visible external dir on Android.
 * Attachments are private app data, so they go to Application Support.
 */
class IosStorageLocator : StorageLocator {
    override fun modelsBaseDir(): String = IosFiles.ensureDir("${IosFiles.documentsDir}/$MODELS_DIR_NAME")
    override fun importsBaseDir(): String = IosFiles.ensureDir("${IosFiles.documentsDir}/imports")
    override fun attachmentsBaseDir(): String = IosFiles.ensureDir("${IosFiles.appSupportDir}/attachments")

    override fun modelsDisplayPath(customDirUri: String?): String {
        if (customDirUri.isNullOrBlank()) return "En mi iPhone › IA Chat › $MODELS_DIR_NAME"
        return IosFiles.pathFromUri(customDirUri)
    }

    companion object {
        const val MODELS_DIR_NAME = "nmiac_models"
    }
}

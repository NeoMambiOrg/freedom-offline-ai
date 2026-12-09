// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.storage

import com.neomambi.freedom.offlineai.OfflineAi
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.neomambi.freedom.offlineai.storage.ImportProgress
import com.neomambi.freedom.offlineai.storage.ModelImporter
import com.neomambi.freedom.offlineai.storage.StorageLocator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File
import java.io.FileOutputStream

class SafImporter(
    private val context: Context,
    private val storage: StorageLocator,
) : ModelImporter {

    override fun importFromUri(uri: String, displayName: String): Flow<ImportProgress> = flow {
        val parsed = Uri.parse(uri)
        val sanitized = sanitizeName(displayName)
        val total = queryFileSize(parsed) ?: -1L
        val targetDir = File(storage.importsBaseDir())
        if (!targetDir.exists()) targetDir.mkdirs()
        val targetFile = uniqueDest(File(targetDir, sanitized))

        emit(ImportProgress(0L, total, false))

        try {
            context.contentResolver.openInputStream(parsed).use { input ->
                if (input == null) error(OfflineAi.strings.importSourceOpenFailed)
                FileOutputStream(targetFile).use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    var copied = 0L
                    var lastEmit = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        copied += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= EMIT_INTERVAL_MS) {
                            lastEmit = now
                            emit(ImportProgress(copied, total, false))
                        }
                    }
                    output.flush()
                    emit(ImportProgress(copied, total, true, resultPath = targetFile.absolutePath))
                }
            }
        } catch (t: Throwable) {
            targetFile.delete()
            emit(ImportProgress(0L, total, true, error = t.message ?: OfflineAi.strings.unknownError))
        }
    }.flowOn(Dispatchers.IO)

    private fun queryFileSize(uri: Uri): Long? {
        val cursor = context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null) ?: return null
        cursor.use {
            if (it.moveToFirst()) {
                val idx = it.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && !it.isNull(idx)) return it.getLong(idx)
            }
        }
        return null
    }

    private fun sanitizeName(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
        return if (cleaned.isBlank()) "modelo_${System.currentTimeMillis()}.bin" else cleaned
    }

    private fun uniqueDest(file: File): File {
        if (!file.exists()) return file
        val name = file.nameWithoutExtension
        val ext = file.extension.takeIf { it.isNotBlank() }?.let { ".$it" } ?: ""
        var i = 1
        while (true) {
            val candidate = File(file.parentFile, "${name}_$i$ext")
            if (!candidate.exists()) return candidate
            i++
        }
    }

    companion object {
        private const val BUFFER_SIZE = 8 * 1024
        private const val EMIT_INTERVAL_MS = 200L
    }
}

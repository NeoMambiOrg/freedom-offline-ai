// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.storage

import com.neomambi.freedom.offlineai.OfflineAi
import com.neomambi.freedom.offlineai.storage.ImportProgress
import com.neomambi.freedom.offlineai.storage.ModelImporter
import com.neomambi.freedom.offlineai.storage.StorageLocator
import com.neomambi.freedom.offlineai.platform.IosFiles
import kotlin.time.Clock
import kotlinx.cinterop.autoreleasepool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import platform.Foundation.NSFileHandle
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.closeFile
import platform.Foundation.fileHandleForReadingAtPath
import platform.Foundation.fileHandleForWritingAtPath
import platform.Foundation.readDataOfLength
import platform.Foundation.writeData

/**
 * Copies a model the user picked in the Files app into the imports dir,
 * streaming in chunks so multi-gigabyte files report progress and never
 * load into memory at once.
 */
class IosModelImporter(
    private val storage: StorageLocator,
) : ModelImporter {

    override fun importFromUri(uri: String, displayName: String): Flow<ImportProgress> = flow {
        val url = NSURL.URLWithString(uri) ?: NSURL.fileURLWithPath(uri)
        val scoped = url.startAccessingSecurityScopedResource()
        val sourcePath = url.path.orEmpty()
        val total = IosFiles.size(sourcePath).takeIf { it > 0 } ?: -1L
        val sanitized = IosFiles.sanitizeFileName(displayName, "modelo_${Clock.System.now().toEpochMilliseconds()}.bin")
        val target = uniqueDest(IosFiles.ensureDir(storage.importsBaseDir()), sanitized)
        emit(ImportProgress(0L, total, false))
        try {
            NSFileManager.defaultManager.createFileAtPath(target, contents = null, attributes = null)
            val input = NSFileHandle.fileHandleForReadingAtPath(sourcePath) ?: error(OfflineAi.strings.importSourceOpenFailed)
            val output = NSFileHandle.fileHandleForWritingAtPath(target) ?: error(OfflineAi.strings.importTargetCreateFailed)
            var copied = 0L
            var lastEmit = 0L
            try {
                while (true) {
                    // Each chunk is an autoreleased NSData; drain it per iteration or
                    // a multi-gigabyte copy accumulates in the pool.
                    val read = autoreleasepool {
                        val chunk = input.readDataOfLength(BUFFER_SIZE.toULong())
                        if (chunk.length > 0u) output.writeData(chunk)
                        chunk.length.toLong()
                    }
                    if (read <= 0L) break
                    copied += read
                    val now = Clock.System.now().toEpochMilliseconds()
                    if (now - lastEmit >= EMIT_INTERVAL_MS) {
                        lastEmit = now
                        emit(ImportProgress(copied, total, false))
                    }
                }
            } finally {
                input.closeFile()
                output.closeFile()
            }
            IosFiles.excludeFromBackup(target)
            emit(ImportProgress(copied, total, true, resultPath = target))
        } catch (t: Throwable) {
            IosFiles.delete(target)
            emit(ImportProgress(0L, total, true, error = t.message ?: OfflineAi.strings.unknownError))
        } finally {
            if (scoped) url.stopAccessingSecurityScopedResource()
        }
    }.flowOn(Dispatchers.IO)

    private fun uniqueDest(dir: String, name: String): String {
        if (!IosFiles.exists("$dir/$name")) return "$dir/$name"
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "").takeIf { it.isNotBlank() }?.let { ".$it" } ?: ""
        var i = 1
        while (IosFiles.exists("$dir/${base}_$i$ext")) i++
        return "$dir/${base}_$i$ext"
    }

    private companion object {
        const val BUFFER_SIZE = 4 * 1024 * 1024
        const val EMIT_INTERVAL_MS = 200L
    }
}

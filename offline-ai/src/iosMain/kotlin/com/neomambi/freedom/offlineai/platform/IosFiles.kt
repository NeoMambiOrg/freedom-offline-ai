// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.platform

import com.neomambi.freedom.offlineai.OfflineAi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSData
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile
import platform.posix.memcpy

/** Filesystem helpers shared by the iOS implementations. Paths are plain POSIX paths. */
object IosFiles {

    val documentsDir: String get() = searchPath(NSDocumentDirectory)
    val appSupportDir: String get() = ensureDir(searchPath(NSApplicationSupportDirectory))
    val cachesDir: String get() = ensureDir(searchPath(NSCachesDirectory))
    val tmpDir: String get() = NSTemporaryDirectory().trimEnd('/')

    private fun searchPath(directory: ULong): String =
        NSSearchPathForDirectoriesInDomains(directory, NSUserDomainMask, true).first() as String

    fun ensureDir(path: String): String {
        val fm = NSFileManager.defaultManager
        if (!fm.fileExistsAtPath(path)) {
            fm.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)
        }
        return path
    }

    fun exists(path: String): Boolean = NSFileManager.defaultManager.fileExistsAtPath(path)

    fun size(path: String): Long {
        val attrs = NSFileManager.defaultManager.attributesOfItemAtPath(path, error = null) ?: return 0L
        return (attrs[NSFileSize] as? NSNumber)?.longLongValue ?: 0L
    }

    fun delete(path: String): Boolean = NSFileManager.defaultManager.removeItemAtPath(path, error = null)

    fun move(from: String, to: String): Result<Unit> = memScoped {
        val fm = NSFileManager.defaultManager
        if (fm.fileExistsAtPath(to)) fm.removeItemAtPath(to, error = null)
        val err = alloc<ObjCObjectVar<NSError?>>()
        if (fm.moveItemAtPath(from, toPath = to, error = err.ptr)) Result.success(Unit)
        else Result.failure(IllegalStateException(err.value?.localizedDescription ?: OfflineAi.strings.fileMoveFailed))
    }

    fun readBytes(path: String): ByteArray {
        val data = NSData.dataWithContentsOfFile(path) ?: error(OfflineAi.strings.fileReadFailed(path))
        return data.toByteArray()
    }

    fun writeBytes(path: String, bytes: ByteArray) {
        path.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }?.let(::ensureDir)
        if (!bytes.toNSData().writeToFile(path, atomically = true)) error(OfflineAi.strings.fileWriteFailed(path))
    }

    /** Keeps multi-gigabyte model files out of iCloud / device backups. */
    fun excludeFromBackup(path: String) {
        NSURL.fileURLWithPath(path).setResourceValue(true, forKey = NSURLIsExcludedFromBackupKey, error = null)
    }

    fun sanitizeFileName(name: String, fallback: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { fallback }

    /** Resolves both `file://` URLs and bare paths to a POSIX path. */
    fun pathFromUri(uri: String): String =
        if (uri.startsWith("file:")) NSURL.URLWithString(uri)?.path ?: uri.removePrefix("file://") else uri
}

fun NSData.toByteArray(): ByteArray {
    val length = this.length.toInt()
    if (length == 0) return ByteArray(0)
    val out = ByteArray(length)
    out.usePinned { memcpy(it.addressOf(0), this.bytes, this.length) }
    return out
}

fun ByteArray.toNSData(): NSData {
    if (isEmpty()) return NSData()
    return usePinned { NSData.create(bytes = it.addressOf(0), length = size.convert()) }
}

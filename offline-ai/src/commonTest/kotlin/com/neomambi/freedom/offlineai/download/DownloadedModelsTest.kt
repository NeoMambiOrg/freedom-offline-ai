// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.download

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DownloadedModelsTest {

    private val big = 2L * 1024 * 1024 * 1024

    @Test
    fun acceptsBinaryModel() {
        val head = byteArrayOf(0x4C, 0x49, 0x54, 0x45, 0x52, 0x54, 0x4C, 0x4D, 0, 1, 2, 3)
        assertNull(DownloadedModels.validate(big, head))
    }

    @Test
    fun rejectsTinyFile() {
        assertTrue(DownloadedModels.validate(512, "x".encodeToByteArray())!!.contains("too small"))
    }

    @Test
    fun rejectsHtmlErrorPage() {
        val reason = DownloadedModels.validate(big, "  <!DOCTYPE html><html>404</html>".encodeToByteArray())
        assertNotNull(reason)
        assertTrue(reason.contains("HTML"))
    }

    @Test
    fun rejectsGitLfsPointer() {
        val pointer = "version https://git-lfs.github.com/spec/v1\noid sha256:abc\nsize 123\n"
        assertTrue(DownloadedModels.validate(big, pointer.encodeToByteArray())!!.contains("Git LFS"))
    }

    @Test
    fun rejectsEmptyHead() {
        assertTrue(DownloadedModels.validate(big, ByteArray(0))!!.contains("empty"))
    }

    @Test
    fun resolvesRelativeAndAbsoluteUrls() {
        assertEquals("https://h.co/a/b.bin", DownloadedModels.resolveUrl("https://h.co/", "/a/b.bin"))
        assertEquals("https://x.co/m", DownloadedModels.resolveUrl("https://h.co", "https://x.co/m"))
    }
}

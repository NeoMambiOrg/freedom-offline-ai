// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.document

import com.neomambi.freedom.offlineai.OfflineAi
import com.neomambi.freedom.offlineai.platform.IosFiles
import platform.Foundation.NSURL
import platform.PDFKit.PDFDocument

/** Extracts the plain text of PDF files, for document search and prompts. */
object PdfTextExtractor {

    fun isPdf(path: String): Boolean {
        if (path.endsWith(".pdf", ignoreCase = true)) return true
        if (!IosFiles.exists(path) || IosFiles.size(path) < 5) return false
        return runCatching {
            IosFiles.readBytes(path).copyOf(5).decodeToString() == "%PDF-"
        }.getOrDefault(false)
    }

    fun extract(path: String, maxChars: Int): String {
        val doc = PDFDocument(uRL = NSURL.fileURLWithPath(path))
        val pageCount = doc.pageCount.toInt()
        val sb = StringBuilder()
        var index = 0
        while (index < pageCount && sb.length < maxChars) {
            doc.pageAtIndex(index.toULong())?.string?.let { sb.append(it) }
            if (index < pageCount - 1) sb.append('\n')
            index++
        }
        val text = sb.toString().trim()
        return if (text.length > maxChars) {
            text.take(maxChars) + OfflineAi.strings.pdfTruncated(maxChars)
        } else {
            text
        }
    }
}

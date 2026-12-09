// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.document

import com.neomambi.freedom.offlineai.OfflineAi
import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File

/** Extracts the plain text of PDF files, for document search and prompts. */
object PdfTextExtractor {

    /** PDFBox needs the application context once, before the first [extract]. Call it from `Application.onCreate`. */
    fun init(context: Context) {
        PDFBoxResourceLoader.init(context.applicationContext)
    }

    fun isPdf(file: File): Boolean {
        if (file.extension.equals("pdf", ignoreCase = true)) return true
        // Sniff magic bytes "%PDF-" just in case the extension is missing.
        if (!file.exists() || file.length() < 5) return false
        return runCatching {
            file.inputStream().use { input ->
                val header = ByteArray(5)
                val read = input.read(header)
                read == 5 && header[0] == '%'.code.toByte() && header[1] == 'P'.code.toByte() &&
                    header[2] == 'D'.code.toByte() && header[3] == 'F'.code.toByte() &&
                    header[4] == '-'.code.toByte()
            }
        }.getOrDefault(false)
    }

    fun extract(file: File, maxChars: Int): String {
        return PDDocument.load(file).use { doc ->
            val stripper = PDFTextStripper().apply {
                sortByPosition = true
            }
            val pageCount = doc.numberOfPages
            val sb = StringBuilder()
            var page = 1
            while (page <= pageCount && sb.length < maxChars) {
                stripper.startPage = page
                stripper.endPage = page
                val pageText = stripper.getText(doc)
                sb.append(pageText)
                if (page < pageCount) sb.append('\n')
                page++
            }
            val text = sb.toString().trim()
            if (text.length > maxChars) {
                text.take(maxChars) + OfflineAi.strings.pdfTruncated(maxChars)
            } else {
                text
            }
        }
    }
}

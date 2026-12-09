// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.rag

object DocumentChunker {

    private const val DEFAULT_CHUNK_CHARS = 800
    private const val DEFAULT_OVERLAP_CHARS = 100

    /**
     * Splits text into overlapping chunks of approximately [chunkSize] characters,
     * preferring sentence/newline boundaries when available.
     */
    fun chunk(
        text: String,
        chunkSize: Int = DEFAULT_CHUNK_CHARS,
        overlap: Int = DEFAULT_OVERLAP_CHARS,
    ): List<String> {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return emptyList()
        if (cleaned.length <= chunkSize) return listOf(cleaned)

        val chunks = mutableListOf<String>()
        var start = 0
        val effectiveOverlap = overlap.coerceIn(0, chunkSize / 2)

        while (start < cleaned.length) {
            val tentativeEnd = (start + chunkSize).coerceAtMost(cleaned.length)
            val end = if (tentativeEnd >= cleaned.length) {
                tentativeEnd
            } else {
                // Try to break at a paragraph or sentence boundary near tentativeEnd.
                val window = cleaned.substring(start, tentativeEnd)
                val paragraph = window.lastIndexOf("\n\n")
                val sentence = listOf(". ", "? ", "! ", ".\n", "?\n", "!\n")
                    .map { window.lastIndexOf(it) }
                    .max()
                val cutInWindow = when {
                    paragraph >= chunkSize / 2 -> paragraph + 2
                    sentence >= chunkSize / 2 -> sentence + 2
                    else -> tentativeEnd - start
                }
                start + cutInWindow
            }
            chunks += cleaned.substring(start, end).trim()
            if (end >= cleaned.length) break
            start = (end - effectiveOverlap).coerceAtLeast(start + 1)
        }
        return chunks.filter { it.isNotEmpty() }
    }
}

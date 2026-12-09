// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.rag

interface TextEmbedder {
    /**
     * Returns true once the underlying model has been loaded successfully.
     * If the user did not provide an embedding model, this stays false and
     * RAG features should be skipped silently.
     */
    val isReady: Boolean

    /**
     * Loads the embedding model. Safe to call multiple times — implementations
     * should be idempotent.
     */
    suspend fun ensureLoaded(): Result<Unit>

    /**
     * Embeds a single text snippet. Returns a unit-normalized vector for
     * cosine-similarity comparisons.
     */
    suspend fun embed(text: String): Result<FloatArray>

    /**
     * Releases native resources. Called when shutting down or under memory pressure.
     */
    suspend fun close()
}

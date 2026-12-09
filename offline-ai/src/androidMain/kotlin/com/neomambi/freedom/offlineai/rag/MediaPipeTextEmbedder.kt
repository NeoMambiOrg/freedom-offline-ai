// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.rag

import com.neomambi.freedom.offlineai.OfflineAi
import android.content.Context
import android.util.Log
import com.google.mediapipe.tasks.components.containers.Embedding
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.text.textembedder.TextEmbedder as MpTextEmbedder
import com.google.mediapipe.tasks.text.textembedder.TextEmbedderResult
import com.neomambi.freedom.offlineai.rag.TextEmbedder
import com.neomambi.freedom.offlineai.rag.VectorMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * MediaPipe Tasks Text Embedder backed implementation.
 *
 * The user is expected to drop a `.tflite` model under one of these locations:
 *   - assets/embeddings/embedder.tflite
 *   - {filesDir}/embeddings/embedder.tflite
 *
 * Recommended models (download from Kaggle / MediaPipe model card):
 *   - average_word_embedder.tflite (~6 MB, 100-dim, fast)
 *   - universal_sentence_encoder.tflite (~25 MB, 100-dim, better quality)
 */
class MediaPipeTextEmbedder(
    private val context: Context,
) : TextEmbedder {

    private val tag = "MpTextEmbedder"
    private val mutex = Mutex()
    private var embedder: MpTextEmbedder? = null

    override val isReady: Boolean
        get() = embedder != null

    override suspend fun ensureLoaded(): Result<Unit> = mutex.withLock {
        if (embedder != null) return@withLock Result.success(Unit)
        return@withLock runCatching {
            withContext(Dispatchers.IO) {
                val baseOptions = resolveBaseOptions()
                    ?: error(OfflineAi.strings.embedderModelMissing(context.filesDir.toString()))
                val options = MpTextEmbedder.TextEmbedderOptions.builder()
                    .setBaseOptions(baseOptions)
                    .setQuantize(false)
                    .setL2Normalize(true)
                    .build()
                embedder = MpTextEmbedder.createFromOptions(context, options)
            }
        }.onFailure { Log.w(tag, "ensureLoaded failed: ${it.message}") }
    }

    override suspend fun embed(text: String): Result<FloatArray> {
        if (text.isBlank()) return Result.success(FloatArray(0))
        ensureLoaded().onFailure { return Result.failure(it) }
        val ref = embedder ?: return Result.failure(IllegalStateException("Embedder no inicializado"))
        return runCatching {
            withContext(Dispatchers.Default) {
                val result: TextEmbedderResult = ref.embed(text)
                val embedding: Embedding = result.embeddingResult().embeddings().first()
                val floatArray = embedding.floatEmbedding()
                if (floatArray.isNotEmpty()) VectorMath.normalize(floatArray) else floatArray
            }
        }
    }

    override suspend fun close() = mutex.withLock {
        runCatching { embedder?.close() }
        embedder = null
    }

    private fun resolveBaseOptions(): BaseOptions? {
        // Preference 1: external override under filesDir (so power users can swap models
        // without rebuilding the APK).
        val externalFile = File(context.filesDir, "embeddings/embedder.tflite")
        if (externalFile.exists() && externalFile.length() > 0) {
            return BaseOptions.builder()
                .setModelAssetPath(externalFile.absolutePath)
                .build()
        }
        // Preference 2: bundled asset.
        val assetCandidate = "embeddings/embedder.tflite"
        return runCatching {
            context.assets.open(assetCandidate).use { /* exists check */ }
            BaseOptions.builder().setModelAssetPath(assetCandidate).build()
        }.getOrNull()
    }
}

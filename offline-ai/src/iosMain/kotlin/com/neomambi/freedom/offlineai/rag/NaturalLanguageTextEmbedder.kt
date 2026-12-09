// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.rag

import com.neomambi.freedom.offlineai.rag.TextEmbedder
import com.neomambi.freedom.offlineai.rag.VectorMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import platform.NaturalLanguage.NLEmbedding
import platform.NaturalLanguage.NLLanguageEnglish
import platform.NaturalLanguage.NLLanguageSpanish

/**
 * Document-search embeddings without a model file to provide (the Android
 * MediaPipe embedder needs one). Tries, in order:
 *  1. Apple's sentence embedding (NaturalLanguage), Spanish then English;
 *  2. Apple's Spanish word embedding, averaged over the words;
 *  3. [LexicalHashEmbedder], always available offline.
 * Apple ships 1 and 2 as system assets that may be missing (e.g. on the
 * simulator or a device that never downloaded them), so 3 guarantees the
 * feature works. Each source yields a different dimension, so vectors from
 * different sources never get compared (cosine similarity returns 0).
 */
class NaturalLanguageTextEmbedder : TextEmbedder {

    private val mutex = Mutex()
    private var embed: ((String) -> FloatArray)? = null

    override val isReady: Boolean
        get() = embed != null

    override suspend fun ensureLoaded(): Result<Unit> = mutex.withLock {
        if (embed != null) return@withLock Result.success(Unit)
        runCatching {
            withContext(Dispatchers.IO) {
                embed = sentenceEmbedding() ?: wordEmbedding() ?: LexicalHashEmbedder::embed
            }
        }
    }

    override suspend fun embed(text: String): Result<FloatArray> {
        if (text.isBlank()) return Result.success(FloatArray(0))
        ensureLoaded().onFailure { return Result.failure(it) }
        val fn = embed ?: return Result.failure(IllegalStateException("Embedder no inicializado"))
        return runCatching {
            withContext(Dispatchers.Default) {
                val vector = fn(text)
                if (vector.isNotEmpty()) VectorMath.normalize(vector) else vector
            }
        }
    }

    override suspend fun close() = mutex.withLock {
        embed = null
    }

    private fun sentenceEmbedding(): ((String) -> FloatArray)? {
        val embedding = NLEmbedding.sentenceEmbeddingForLanguage(NLLanguageSpanish)
            ?: NLEmbedding.sentenceEmbeddingForLanguage(NLLanguageEnglish)
            ?: return null
        return { text -> embedding.vectorForString(text)?.toFloatArray() ?: FloatArray(0) }
    }

    private fun wordEmbedding(): ((String) -> FloatArray)? {
        val embedding = NLEmbedding.wordEmbeddingForLanguage(NLLanguageSpanish) ?: return null
        val dimension = embedding.dimension.toInt()
        return { text ->
            val sum = FloatArray(dimension)
            var count = 0
            for (word in LexicalHashEmbedder.words(text)) {
                val vector = embedding.vectorForString(word)?.toFloatArray() ?: continue
                for (i in 0 until minOf(dimension, vector.size)) sum[i] += vector[i]
                count++
            }
            if (count == 0) FloatArray(0) else sum
        }
    }

    private fun List<*>.toFloatArray() = FloatArray(size) { i -> (this[i] as Number).toFloat() }
}

/**
 * Bag of words + character trigrams hashed into a fixed-size vector. Purely
 * lexical: it matches shared words and word fragments (so "presupuestos"
 * still finds "presupuesto"), not meaning — good enough to pull the right
 * chunks out of a document the user is asking about.
 */
internal object LexicalHashEmbedder {
    const val DIMENSION = 1024

    fun embed(text: String): FloatArray {
        val vector = FloatArray(DIMENSION)
        for (word in words(text)) {
            vector[bucket(word)] += 1f
            val padded = "^$word$"
            for (i in 0..padded.length - 3) vector[bucket(padded.substring(i, i + 3))] += 0.5f
        }
        return vector
    }

    fun words(text: String): List<String> =
        text.lowercase()
            .map { FOLD[it] ?: it }
            .joinToString("")
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length > 1 && it !in STOPWORDS }

    // FNV-1a: stable across launches and platforms, unlike String.hashCode guarantees.
    private fun bucket(token: String): Int {
        var hash = 0x811C9DC5.toInt()
        for (c in token) {
            hash = hash xor c.code
            hash *= 0x01000193
        }
        return (hash.toUInt() % DIMENSION.toUInt()).toInt()
    }

    private val FOLD = mapOf('á' to 'a', 'é' to 'e', 'í' to 'i', 'ó' to 'o', 'ú' to 'u', 'ü' to 'u', 'ñ' to 'n')

    private val STOPWORDS = setOf(
        "el", "la", "los", "las", "un", "una", "unos", "unas", "de", "del", "al", "en", "y", "o", "que",
        "es", "son", "por", "para", "con", "se", "su", "sus", "lo", "le", "les", "me", "mi", "tu", "como",
        "mas", "pero", "si", "no", "ya", "este", "esta", "esto", "ese", "esa", "the", "of", "and", "to", "is",
    )
}

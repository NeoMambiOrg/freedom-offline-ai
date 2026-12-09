// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.rag

import com.neomambi.freedom.offlineai.rag.VectorMath
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class NaturalLanguageTextEmbedderTest {

    @Test
    fun ranksRelatedSentencesAboveUnrelatedOnes() = runBlocking {
        val embedder = NaturalLanguageTextEmbedder()
        assertTrue(embedder.ensureLoaded().isSuccess)
        val query = embedder.embed("¿Cuánto dinero tiene el presupuesto del proyecto?").getOrThrow()
        val related = embedder.embed("El presupuesto anual del proyecto es de 4500 pesos.").getOrThrow()
        val unrelated = embedder.embed("El gato duerme en el sofá de la sala.").getOrThrow()
        assertTrue(query.isNotEmpty())
        assertTrue(
            VectorMath.cosineSimilarity(query, related) > VectorMath.cosineSimilarity(query, unrelated),
            "related sentence should rank higher",
        )
    }
}

class LexicalHashEmbedderTest {

    @Test
    fun matchesInflectionsAndAccents() {
        val query = VectorMath.normalize(LexicalHashEmbedder.embed("presupuestos del año"))
        val doc = VectorMath.normalize(LexicalHashEmbedder.embed("El presupuesto anual: año 2026"))
        val other = VectorMath.normalize(LexicalHashEmbedder.embed("Receta de arroz con pollo"))
        assertTrue(VectorMath.cosineSimilarity(query, doc) > VectorMath.cosineSimilarity(query, other))
    }

    @Test
    fun isStableAcrossCalls() {
        assertTrue(LexicalHashEmbedder.embed("La Habana").contentEquals(LexicalHashEmbedder.embed("la habana")))
    }
}

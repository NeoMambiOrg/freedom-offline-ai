// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.inference

import com.neomambi.freedom.offlineai.model.ModelInfo
import com.neomambi.freedom.offlineai.model.SamplerDefaults
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

data class TokenChunk(
    val deltaText: String,
    val deltaThinking: String? = null,
    val done: Boolean = false,
    val errorMessage: String? = null,
)

/** Single user/assistant turn used to rehydrate the engine's conversation. */
data class ConversationTurn(
    val isUser: Boolean,
    val text: String,
)

sealed interface EngineState {
    data object Idle : EngineState
    data class Loading(val modelId: String) : EngineState
    data class Ready(val modelId: String) : EngineState
    data class Error(val modelId: String?, val message: String) : EngineState
}

interface InferenceEngine {
    val state: StateFlow<EngineState>

    /** True while a generation flow is being collected. Used to avoid unloading mid-stream. */
    val isBusy: StateFlow<Boolean>

    suspend fun load(
        model: ModelInfo,
        supportImage: Boolean,
        supportAudio: Boolean,
        sampler: SamplerDefaults = model.sampler,
        systemInstruction: String? = null,
        enableSpeculativeDecoding: Boolean = false,
    ): Result<Unit>

    suspend fun unload()

    /**
     * Best-effort cancellation of an in-flight [load]: sets a flag that the engine
     * checks once the native init returns, immediately unloading what it just
     * created. The native JNI itself cannot be interrupted, so this finishes
     * asynchronously — the caller observes the cancellation via [state] going
     * back to [EngineState.Idle].
     */
    fun cancelLoad()

    /**
     * Recreates the engine's conversation, optionally seeding it with a list of
     * prior turns so the model can continue an existing dialogue with full
     * context. Pass an empty [history] for a fresh conversation.
     */
    suspend fun resetConversation(
        systemInstruction: String? = null,
        history: List<ConversationTurn> = emptyList(),
    )

    /**
     * [enableThinking] only reaches models whose file declares thinking
     * support; for the rest it is ignored.
     */
    fun generate(
        text: String,
        images: List<ByteArray> = emptyList(),
        audioWavs: List<ByteArray> = emptyList(),
        enableThinking: Boolean = false,
    ): Flow<TokenChunk>

    /**
     * Tokens currently held by the conversation's KV cache, or null when no
     * conversation is loaded. Used to compact the context before it overflows.
     */
    fun tokenCount(): Int?

    suspend fun stop()

    fun activeModelId(): String?

    /**
     * Backend the loaded model actually runs on. It can be CPU for a model
     * configured for GPU when the GPU rejected it and the load fell back
     * ([BackendFallback]). Null when nothing is loaded.
     */
    fun activeBackend(): com.neomambi.freedom.offlineai.model.ModelBackend? = null
}

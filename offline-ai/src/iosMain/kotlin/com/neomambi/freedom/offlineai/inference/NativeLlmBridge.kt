// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.inference

import platform.Foundation.NSData

/**
 * LiteRT-LM on iOS is a Swift-only API, which Kotlin/Native cannot call
 * directly. The Swift side (`LiteRtLlmBridge.swift` in iosApp) implements
 * this interface and hands it over through [com.neomambi.iachat.IosPlatformBridges]
 * before Koin starts. Every method is non-blocking: results come back through
 * the callback objects, possibly on a background thread.
 */
interface NativeLlmBridge {
    /** What the `.litertlm` file declares; older files report nothing. */
    fun readCapabilities(modelPath: String): NativeModelCapabilities

    /** Creates and initializes the engine, replacing any previous one. */
    fun loadEngine(config: NativeEngineConfig, completion: NativeCompletion)

    /** Replaces the active conversation (cancelling any in-flight generation first). */
    fun createConversation(config: NativeConversationConfig, completion: NativeCompletion)

    /**
     * Streams a reply for one user turn. [thinkingFlag] is only forwarded to the
     * chat template when [sendThinkingFlag] is true — models without thinking
     * support must not see the key at all.
     */
    fun sendMessage(
        text: String,
        images: List<NSData>,
        audios: List<NSData>,
        sendThinkingFlag: Boolean,
        thinkingFlag: Boolean,
        listener: NativeStreamListener,
    )

    fun cancel()

    /** Tokens in the conversation's KV cache, or -1 when unknown. */
    fun kvCacheTokenCount(): Int

    /** Releases the conversation and the engine. Synchronous. */
    fun unload()
}

class NativeModelCapabilities(
    val thinking: Boolean,
    val speculativeDecoding: Boolean,
)

class NativeEngineConfig(
    val modelPath: String,
    val useGpu: Boolean,
    val visionEnabled: Boolean,
    val visionGpu: Boolean,
    val audioEnabled: Boolean,
    val maxNumTokens: Int,
    val cacheDir: String,
    val enableSpeculativeDecoding: Boolean,
)

class NativeConversationConfig(
    val topK: Int,
    val topP: Float,
    val temperature: Float,
    val systemInstruction: String?,
    val history: List<NativeTurn>,
)

class NativeTurn(val isUser: Boolean, val text: String)

interface NativeCompletion {
    /** [error] is null on success. */
    fun complete(error: String?)
}

interface NativeStreamListener {
    fun onChunk(text: String, thought: String?)
    fun onDone()
    fun onError(message: String, cancelled: Boolean)
}

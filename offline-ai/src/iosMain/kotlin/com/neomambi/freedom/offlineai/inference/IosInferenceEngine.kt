// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC
//
// Portions of this file may be adapted from Google AI Edge Gallery
// (https://github.com/google-ai-edge/gallery), Copyright 2025-2026 Google LLC,
// licensed under the Apache License, Version 2.0. Modified by Neo Mambi, LLC:
// rewritten for Kotlin Multiplatform (Android and iOS). See NOTICE.

package com.neomambi.freedom.offlineai.inference

import com.neomambi.freedom.offlineai.OfflineAi
import com.neomambi.freedom.offlineai.inference.BackendFallback
import com.neomambi.freedom.offlineai.inference.ConversationTurn
import com.neomambi.freedom.offlineai.inference.EngineState
import com.neomambi.freedom.offlineai.inference.InferenceEngine
import com.neomambi.freedom.offlineai.inference.TokenChunk
import com.neomambi.freedom.offlineai.model.ModelBackend
import com.neomambi.freedom.offlineai.model.ModelInfo
import com.neomambi.freedom.offlineai.model.SamplerDefaults
import com.neomambi.freedom.offlineai.platform.IosFiles
import com.neomambi.freedom.offlineai.platform.toNSData
import kotlin.concurrent.AtomicInt
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** [InferenceEngine] over LiteRT-LM's Swift API, reached through [NativeLlmBridge]. */
class IosInferenceEngine(
    private val bridge: NativeLlmBridge,
) : InferenceEngine {

    private val mutex = Mutex()
    private val _state = MutableStateFlow<EngineState>(EngineState.Idle)
    override val state: StateFlow<EngineState> = _state.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    override val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val cancelLoadFlag = AtomicInt(0)

    private var activeModel: ModelInfo? = null
    private var activeSampler: SamplerDefaults = SamplerDefaults()
    private var activeSystemInstruction: String? = null
    private var activeSupportsThinking: Boolean = false
    private var hasConversation = false

    private var activeBackendValue: ModelBackend? = null

    override fun activeModelId(): String? = activeModel?.id

    override fun activeBackend(): ModelBackend? = activeBackendValue

    private fun isCancelRequested(): Boolean = cancelLoadFlag.value == 1

    override suspend fun load(
        model: ModelInfo,
        supportImage: Boolean,
        supportAudio: Boolean,
        sampler: SamplerDefaults,
        systemInstruction: String?,
        enableSpeculativeDecoding: Boolean,
    ): Result<Unit> = mutex.withLock {
        if (activeModel?.id == model.id) return@withLock Result.success(Unit)
        if (!IosFiles.exists(model.localPath)) {
            val msg = OfflineAi.strings.modelFileNotFound(model.localPath)
            _state.value = EngineState.Error(model.id, msg)
            return@withLock Result.failure(IllegalStateException(msg))
        }
        unloadInternal()
        cancelLoadFlag.value = 0
        _state.value = EngineState.Loading(model.id)
        val capabilities = bridge.readCapabilities(model.localPath)
        // A GPU that rejects the model ("Some ops are not accelerated", "GPU
        // accelerator is not supported") gets one retry on the CPU, as in AI
        // Edge Gallery 1.0.23.
        var useGpu = model.backend == ModelBackend.GPU
        val visionEnabled = supportImage && model.supportImage
        // Mirror the model's backend for vision, as on Android. The Metal
        // vision delegate is only applied when the conversation is created,
        // so a GPU that rejects it gets one retry with vision on the CPU.
        var visionGpu = useGpu && visionEnabled
        while (true) {
            val engineError = await { done ->
                bridge.loadEngine(
                    NativeEngineConfig(
                        modelPath = model.localPath,
                        useGpu = useGpu,
                        visionEnabled = visionEnabled,
                        visionGpu = visionGpu,
                        audioEnabled = supportAudio && model.supportAudio,
                        maxNumTokens = model.maxNumTokens,
                        cacheDir = IosFiles.cachesDir,
                        enableSpeculativeDecoding = enableSpeculativeDecoding && capabilities.speculativeDecoding,
                    ),
                    done,
                )
            }
            if (engineError != null) {
                if (useGpu && !isCancelRequested() && BackendFallback.shouldRetryOnCpu(ModelBackend.GPU, engineError)) {
                    println("[IosInferenceEngine] GPU load failed, retrying on CPU: $engineError")
                    useGpu = false
                    visionGpu = false
                    continue
                }
                return@withLock fail(model.id, engineError)
            }
            if (cancelLoadFlag.compareAndSet(1, 0)) return@withLock cancelled()

            val conversationError = await { done ->
                bridge.createConversation(conversationConfig(sampler, systemInstruction, emptyList()), done)
            }
            if (conversationError == null) break
            if (visionGpu && conversationError.contains("vision", ignoreCase = true)) {
                println("[IosInferenceEngine] GPU vision rejected, retrying on CPU: $conversationError")
                visionGpu = false
                continue
            }
            if (useGpu && BackendFallback.shouldRetryOnCpu(ModelBackend.GPU, conversationError)) {
                println("[IosInferenceEngine] GPU conversation failed, retrying on CPU: $conversationError")
                useGpu = false
                visionGpu = false
                continue
            }
            return@withLock fail(model.id, conversationError)
        }
        if (cancelLoadFlag.compareAndSet(1, 0)) return@withLock cancelled()

        activeModel = model
        activeSampler = sampler
        activeSystemInstruction = systemInstruction
        activeSupportsThinking = capabilities.thinking
        activeBackendValue = if (useGpu) ModelBackend.GPU else ModelBackend.CPU
        hasConversation = true
        _state.value = EngineState.Ready(model.id)
        Result.success(Unit)
    }

    private fun fail(modelId: String, message: String): Result<Unit> {
        println("[IosInferenceEngine] load failed: $message")
        unloadInternal()
        _state.value = EngineState.Error(modelId, message.ifBlank { OfflineAi.strings.modelLoadFailed })
        return Result.failure(IllegalStateException(message))
    }

    private fun cancelled(): Result<Unit> {
        unloadInternal()
        return Result.failure(CancellationException("Carga cancelada por el usuario"))
    }

    override suspend fun unload() = mutex.withLock { unloadInternal() }

    override fun cancelLoad() {
        // The native init can't be interrupted; the flag is checked once it returns.
        cancelLoadFlag.value = 1
    }

    override suspend fun resetConversation(
        systemInstruction: String?,
        history: List<ConversationTurn>,
    ) = mutex.withLock {
        val modelId = activeModel?.id ?: return@withLock
        if (history.isNotEmpty()) _state.value = EngineState.Loading(modelId)
        val turns = history.filter { it.text.isNotBlank() }.map { NativeTurn(it.isUser, it.text) }
        val error = await { done ->
            bridge.createConversation(
                conversationConfig(activeSampler, systemInstruction ?: activeSystemInstruction, turns),
                done,
            )
        }
        if (error == null) {
            hasConversation = true
            _state.value = EngineState.Ready(modelId)
        } else {
            println("[IosInferenceEngine] resetConversation failed: $error")
            _state.value = EngineState.Error(modelId, error.ifBlank { OfflineAi.strings.conversationResetFailed })
        }
    }

    override fun generate(
        text: String,
        images: List<ByteArray>,
        audioWavs: List<ByteArray>,
        enableThinking: Boolean,
    ): Flow<TokenChunk> = callbackFlow {
        if (!hasConversation) {
            trySend(TokenChunk("", null, true, "Modelo no cargado"))
            close()
            return@callbackFlow
        }
        _isBusy.value = true
        bridge.sendMessage(
            text = text,
            images = images.map { it.toNSData() },
            audios = audioWavs.map { it.toNSData() },
            sendThinkingFlag = activeSupportsThinking,
            thinkingFlag = enableThinking,
            listener = object : NativeStreamListener {
                override fun onChunk(text: String, thought: String?) {
                    trySend(TokenChunk(deltaText = text, deltaThinking = thought, done = false))
                }

                override fun onDone() {
                    trySend(TokenChunk(deltaText = "", done = true))
                    close()
                }

                override fun onError(message: String, cancelled: Boolean) {
                    if (cancelled) {
                        trySend(TokenChunk(deltaText = "", done = true))
                        close()
                    } else {
                        println("[IosInferenceEngine] inference error: $message")
                        val friendly = friendlyInferenceError(message, OfflineAi.strings.inferenceFailed)
                        trySend(TokenChunk(deltaText = "", done = true, errorMessage = friendly))
                        close(IllegalStateException(friendly))
                    }
                }
            },
        )
        awaitClose {
            _isBusy.value = false
            bridge.cancel()
        }
    }

    override fun tokenCount(): Int? =
        if (hasConversation) bridge.kvCacheTokenCount().takeIf { it >= 0 } else null

    override suspend fun stop() {
        bridge.cancel()
    }

    private fun unloadInternal() {
        bridge.unload()
        hasConversation = false
        activeModel = null
        activeSupportsThinking = false
        activeBackendValue = null
        _state.value = EngineState.Idle
    }

    private fun conversationConfig(
        sampler: SamplerDefaults,
        systemInstruction: String?,
        history: List<NativeTurn>,
    ) = NativeConversationConfig(
        topK = sampler.topK,
        topP = sampler.topP,
        temperature = sampler.temperature,
        systemInstruction = systemInstruction,
        history = history,
    )

    private suspend fun await(call: (NativeCompletion) -> Unit): String? =
        suspendCancellableCoroutine { cont ->
            call(object : NativeCompletion {
                override fun complete(error: String?) {
                    if (cont.isActive) cont.resume(error)
                }
            })
        }

    /** Same mapping as Android: outdated chat templates get an actionable message. */
    private fun friendlyInferenceError(raw: String, fallback: String): String =
        if (raw.contains("Failed to apply template")) OfflineAi.strings.outdatedModel else raw.ifBlank { fallback }
}

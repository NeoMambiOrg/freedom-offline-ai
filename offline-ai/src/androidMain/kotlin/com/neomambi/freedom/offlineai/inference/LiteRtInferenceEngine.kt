// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC
//
// Portions of this file may be adapted from Google AI Edge Gallery
// (https://github.com/google-ai-edge/gallery), Copyright 2025-2026 Google LLC,
// licensed under the Apache License, Version 2.0. Modified by Neo Mambi, LLC:
// rewritten for Kotlin Multiplatform (Android and iOS). See NOTICE.

package com.neomambi.freedom.offlineai.inference

import com.neomambi.freedom.offlineai.OfflineAi
import android.content.Context
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.ModelInfo as LiteRtModelInfo
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.android.gms.tflite.client.TfLiteInitializationOptions
import com.google.android.gms.tflite.java.TfLite
import com.neomambi.freedom.offlineai.inference.BackendFallback
import com.neomambi.freedom.offlineai.inference.ConversationTurn
import com.neomambi.freedom.offlineai.inference.EngineState
import com.neomambi.freedom.offlineai.inference.InferenceEngine
import com.neomambi.freedom.offlineai.inference.TokenChunk
import com.neomambi.freedom.offlineai.model.ModelBackend
import com.neomambi.freedom.offlineai.model.ModelInfo
import com.neomambi.freedom.offlineai.model.SamplerDefaults
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class LiteRtInferenceEngine(
    private val context: Context,
) : InferenceEngine {

    private val tag = "LiteRtEngine"

    private val mutex = Mutex()
    private val _state = MutableStateFlow<EngineState>(EngineState.Idle)
    override val state: StateFlow<EngineState> = _state.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    override val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val tfliteInitialized = AtomicBoolean(false)
    private val cancelLoadFlag = AtomicBoolean(false)

    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private var activeModel: ModelInfo? = null
    private var activeSupportImage: Boolean = false
    private var activeSupportAudio: Boolean = false
    private var activeSampler: SamplerDefaults = SamplerDefaults()
    private var activeSystemInstruction: String? = null
    private var activeSupportsThinking: Boolean = false

    private var activeBackendValue: ModelBackend? = null

    override fun activeModelId(): String? = activeModel?.id

    override fun activeBackend(): ModelBackend? = activeBackendValue

    @OptIn(ExperimentalApi::class)
    override suspend fun load(
        model: ModelInfo,
        supportImage: Boolean,
        supportAudio: Boolean,
        sampler: SamplerDefaults,
        systemInstruction: String?,
        enableSpeculativeDecoding: Boolean,
    ): Result<Unit> = mutex.withLock {
        if (activeModel?.id == model.id) return@withLock Result.success(Unit)
        if (!File(model.localPath).exists()) {
            val msg = OfflineAi.strings.modelFileNotFound(model.localPath)
            _state.value = EngineState.Error(model.id, msg)
            return@withLock Result.failure(IllegalStateException(msg))
        }
        unloadInternal()
        // Fresh cancellation flag for this load attempt — any previous cancel
        // request from a prior load only applies to that load.
        cancelLoadFlag.set(false)
        _state.value = EngineState.Loading(model.id)
        return@withLock runCatching {
            ensureTfliteInitialized()
            withContext(Dispatchers.Default) {
                val capabilities = readCapabilities(model.localPath)
                // A GPU that rejects the model ("Some ops are not accelerated",
                // "GPU accelerator is not supported") gets one retry on the CPU,
                // as in AI Edge Gallery 1.0.23.
                var backendUsed = model.backend
                val (newEngine, newConversation) = try {
                    createEngine(model, backendUsed, supportImage, supportAudio, sampler, systemInstruction,
                        enableSpeculativeDecoding && capabilities.speculativeDecoding)
                } catch (t: Throwable) {
                    if (t is CancellationException || !BackendFallback.shouldRetryOnCpu(backendUsed, t.message)) throw t
                    Log.w(tag, "GPU load failed, retrying on CPU: ${t.message}")
                    backendUsed = ModelBackend.CPU
                    createEngine(model, backendUsed, supportImage, supportAudio, sampler, systemInstruction,
                        enableSpeculativeDecoding && capabilities.speculativeDecoding)
                }
                engine = newEngine
                conversation = newConversation
                activeModel = model
                activeSupportImage = supportImage && model.supportImage
                activeSupportAudio = supportAudio && model.supportAudio
                activeSampler = sampler
                activeSystemInstruction = systemInstruction
                activeSupportsThinking = capabilities.thinking
                activeBackendValue = backendUsed
                _state.value = EngineState.Ready(model.id)
            }
        }.onFailure { t ->
            if (t is CancellationException) {
                Log.i(tag, "load cancelled by user")
                return@onFailure
            }
            Log.e(tag, "load failed", t)
            _state.value = EngineState.Error(model.id, t.message ?: OfflineAi.strings.modelLoadFailed)
            unloadInternal()
        }
    }

    /**
     * Creates and initializes the engine and its first conversation on [backend].
     * Throws on failure (after releasing what it allocated) and on a user
     * cancellation requested meanwhile.
     */
    @OptIn(ExperimentalApi::class)
    private fun createEngine(
        model: ModelInfo,
        backend: ModelBackend,
        supportImage: Boolean,
        supportAudio: Boolean,
        sampler: SamplerDefaults,
        systemInstruction: String?,
        speculativeDecoding: Boolean,
    ): Pair<Engine, Conversation> {
        val nativeBackend = when (backend) {
            ModelBackend.GPU -> Backend.GPU()
            ModelBackend.CPU -> Backend.CPU()
        }
        // Mirror the model's chosen backend for vision too. Forcing GPU
        // for vision when the user picked CPU triggers a native crash in
        // libLiteRtClGlAccelerator.so on devices whose GPU drivers
        // aren't compatible with LiteRT's GL accelerator — and the JVM
        // can't catch native SIGSEGVs to recover.
        val visionBackend = if (supportImage && model.supportImage) {
            when (backend) {
                ModelBackend.GPU -> Backend.GPU()
                ModelBackend.CPU -> Backend.CPU()
            }
        } else null
        val config = EngineConfig(
            modelPath = model.localPath,
            backend = nativeBackend,
            visionBackend = visionBackend,
            audioBackend = if (supportAudio && model.supportAudio) Backend.CPU() else null,
            maxNumTokens = model.maxNumTokens,
            cacheDir = context.cacheDir.absolutePath,
        )
        val newEngine = Engine(config)
        // The flag is read once by initialize(), so it is reset right
        // after to keep it from leaking into the next load.
        ExperimentalFlags.enableSpeculativeDecoding = speculativeDecoding
        try {
            newEngine.initialize()
        } catch (t: Throwable) {
            try { newEngine.close() } catch (_: Throwable) {}
            throw t
        } finally {
            ExperimentalFlags.enableSpeculativeDecoding = false
        }
        if (cancelLoadFlag.getAndSet(false)) {
            // User asked to cancel mid-init. We can't interrupt the JNI,
            // but we can release everything we just allocated.
            try { newEngine.close() } catch (_: Throwable) {}
            _state.value = EngineState.Idle
            throw CancellationException("Carga cancelada por el usuario")
        }
        // If the conversation can't be created the engine was never
        // published to `engine`, so unloadInternal() won't see it:
        // close it here or its native memory leaks.
        val newConversation = try {
            newEngine.createConversation(
                ConversationConfig(
                    samplerConfig = SamplerConfig(
                        topK = sampler.topK,
                        topP = sampler.topP.toDouble(),
                        temperature = sampler.temperature.toDouble(),
                    ),
                    systemInstruction = systemInstruction?.let { Contents.of(listOf(Content.Text(it))) },
                    tools = emptyList(),
                ),
            )
        } catch (t: Throwable) {
            try { newEngine.close() } catch (_: Throwable) {}
            throw t
        }
        if (cancelLoadFlag.getAndSet(false)) {
            try { newConversation.close() } catch (_: Throwable) {}
            try { newEngine.close() } catch (_: Throwable) {}
            _state.value = EngineState.Idle
            throw CancellationException("Carga cancelada por el usuario")
        }
        return newEngine to newConversation
    }

    override suspend fun unload() = mutex.withLock { unloadInternal() }

    override fun cancelLoad() {
        // Sets the flag; the actual cleanup happens at the next checkpoint
        // inside [load]'s native init sequence. The native JNI itself can't be
        // interrupted, so this is best-effort.
        cancelLoadFlag.set(true)
    }

    override suspend fun resetConversation(
        systemInstruction: String?,
        history: List<ConversationTurn>,
    ) = mutex.withLock {
        val eng = engine ?: return@withLock
        // Cancel any in-flight generation before tearing down the conversation
        // — otherwise we'd close a Conversation while another coroutine is still
        // streaming tokens through it.
        try { conversation?.cancelProcess() } catch (_: Throwable) {}
        try { conversation?.close() } catch (_: Throwable) {}
        val sampler = activeSampler
        val modelId = activeModel?.id ?: return@withLock
        if (history.isNotEmpty()) _state.value = EngineState.Loading(modelId)
        try {
            val initialMessages = history.mapNotNull { turn ->
                if (turn.text.isBlank()) return@mapNotNull null
                val contents = Contents.of(listOf(Content.Text(turn.text)))
                if (turn.isUser) Message.user(contents) else Message.model(contents)
            }
            conversation = withContext(Dispatchers.Default) {
                eng.createConversation(
                    ConversationConfig(
                        samplerConfig = SamplerConfig(
                            topK = sampler.topK,
                            topP = sampler.topP.toDouble(),
                            temperature = sampler.temperature.toDouble(),
                        ),
                        systemInstruction = systemInstruction?.let { Contents.of(listOf(Content.Text(it))) }
                            ?: activeSystemInstruction?.let { Contents.of(listOf(Content.Text(it))) },
                        initialMessages = initialMessages,
                        tools = emptyList(),
                    ),
                )
            }
            _state.value = EngineState.Ready(modelId)
        } catch (t: Throwable) {
            Log.e(tag, "resetConversation failed", t)
            _state.value = EngineState.Error(modelId, t.message ?: OfflineAi.strings.conversationResetFailed)
        }
    }

    override fun generate(
        text: String,
        images: List<ByteArray>,
        audioWavs: List<ByteArray>,
        enableThinking: Boolean,
    ): Flow<TokenChunk> = callbackFlow {
        val convo = conversation
        if (convo == null) {
            trySend(TokenChunk("", null, true, "Modelo no cargado"))
            close()
            return@callbackFlow
        }

        val parts = mutableListOf<Content>()
        for (img in images) parts.add(Content.ImageBytes(img))
        for (audio in audioWavs) parts.add(Content.AudioBytes(audio))
        if (text.isNotBlank()) parts.add(Content.Text(text))

        _isBusy.value = true

        val callback = object : MessageCallback {
            override fun onMessage(message: Message) {
                trySend(
                    TokenChunk(
                        deltaText = message.toString(),
                        deltaThinking = message.channels["thought"],
                        done = false,
                    ),
                )
            }

            override fun onDone() {
                trySend(TokenChunk(deltaText = "", done = true))
                close()
            }

            override fun onError(throwable: Throwable) {
                if (throwable is CancellationException) {
                    trySend(TokenChunk(deltaText = "", done = true))
                    close()
                } else {
                    Log.e(tag, "inference error", throwable)
                    trySend(TokenChunk(deltaText = "", done = true, errorMessage = friendlyInferenceError(throwable, OfflineAi.strings.inferenceFailed)))
                    close(throwable)
                }
            }
        }

        // The value must be a real Boolean: LiteRT-LM serializes this map to
        // JSON for the chat template, and the string "false" is truthy in Jinja.
        val extraContext: Map<String, Any> =
            if (activeSupportsThinking) mapOf("enable_thinking" to enableThinking) else emptyMap()

        try {
            convo.sendMessageAsync(
                Contents.of(parts),
                callback,
                extraContext,
            )
        } catch (t: Throwable) {
            _isBusy.value = false
            trySend(TokenChunk("", null, true, friendlyInferenceError(t, OfflineAi.strings.inferenceStartFailed)))
            close(t)
            return@callbackFlow
        }

        awaitClose {
            _isBusy.value = false
            try { convo.cancelProcess() } catch (_: Throwable) {}
        }
    }

    override fun tokenCount(): Int? =
        runCatching { conversation?.getTokenCount() }.getOrNull()

    override suspend fun stop() {
        try { conversation?.cancelProcess() } catch (_: Throwable) {}
    }

    private fun unloadInternal() {
        try { conversation?.close() } catch (_: Throwable) {}
        try { engine?.close() } catch (_: Throwable) {}
        conversation = null
        engine = null
        activeModel = null
        activeSupportsThinking = false
        activeBackendValue = null
        _state.value = EngineState.Idle
    }

    private data class FileCapabilities(val thinking: Boolean, val speculativeDecoding: Boolean)

    /** Reads what the .litertlm file declares; older files simply report nothing. */
    private fun readCapabilities(path: String): FileCapabilities = try {
        LiteRtModelInfo.from(path).use { info ->
            if (info is LiteRtModelInfo.Llm) {
                FileCapabilities(
                    thinking = info.supportsThinking(),
                    speculativeDecoding = info.hasSpeculativeDecodingSupport(),
                )
            } else {
                FileCapabilities(thinking = false, speculativeDecoding = false)
            }
        }
    } catch (t: Throwable) {
        Log.w(tag, "could not read the model capabilities: ${t.message}")
        FileCapabilities(thinking = false, speculativeDecoding = false)
    }

    /**
     * Model files downloaded for an older runtime can carry a chat template
     * the current one rejects (Qwen 2.5 before its 0.18 refresh). The raw
     * native message is useless to the user, so point them to the fix.
     */
    private fun friendlyInferenceError(t: Throwable, fallback: String): String {
        val raw = t.message.orEmpty()
        return if (raw.contains("Failed to apply template")) {
            OfflineAi.strings.outdatedModel
        } else {
            raw.ifBlank { fallback }
        }
    }


    private suspend fun ensureTfliteInitialized() {
        if (tfliteInitialized.get()) return
        try {
            val options = TfLiteInitializationOptions.builder()
                .setEnableGpuDelegateSupport(true)
                .build()
            TfLite.initialize(context, options).await()
            tfliteInitialized.set(true)
        } catch (t: Throwable) {
            Log.w(tag, "TfLite Play Services init failed (continuing): ${t.message}")
            // Fall back to CPU-only init.
            runCatching { TfLite.initialize(context).await() }
                .onSuccess { tfliteInitialized.set(true) }
        }
    }
}

// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

import Foundation
import os
import LiteRTLM
import ComposeApp // Replace with the name of the Kotlin framework that exports the SDK.

/// Swift implementation of the Kotlin `NativeLlmBridge`: LiteRT-LM's iOS API
/// is Swift-only, so the shared `IosInferenceEngine` drives it through here.
///
/// Every engine/conversation operation runs on one serial chain of tasks, so a
/// load, a conversation reset and an unload can never interleave even when the
/// Kotlin side cancels the coroutine that was waiting for one of them.
final class LiteRtLlmBridge: NativeLlmBridge {

    /// Error shown when a model cannot fit in memory (needed, available). Replace it to localise.
    /// It must contain "not enough memory" (or the app's equivalent listed in
    /// `BackendFallback`) so a failed GPU load is not retried on the CPU.
    static var insufficientMemoryText: (String, String) -> String = { needed, available in
        "This device does not have enough memory for this model " +
            "(it needs about \(needed) and \(available) are available). " +
            "Try a smaller model or close other apps."
    }

    private let lock = NSLock()
    private var tail: Task<Void, Never>?
    private var engine: LiteRTLM.Engine?
    private var conversation: LiteRTLM.Conversation?
    private var generation: Task<Void, Never>?
    private var generationId = 0
    private var cancelRequested = false

    func readCapabilities(modelPath: String) -> NativeModelCapabilities {
        guard let llm = LiteRTLM.ModelInfo(modelPath: modelPath)?.llm else {
            return NativeModelCapabilities(thinking: false, speculativeDecoding: false)
        }
        return NativeModelCapabilities(
            thinking: llm.supportsThinking(),
            speculativeDecoding: llm.hasSpeculativeDecodingSupport()
        )
    }

    func loadEngine(config: NativeEngineConfig, completion: NativeCompletion) {
        enqueue { [self] in
            await stopGeneration()
            setState(engine: nil, conversation: nil)
            // Loading a model that doesn't fit gets the app killed by jetsam
            // (App Review saw it as a crash), so refuse it up front.
            if let message = Self.insufficientMemoryMessage(modelPath: config.modelPath) {
                completion.complete(error: message)
                return
            }
            do {
                let engineConfig = try EngineConfig(
                    modelPath: config.modelPath,
                    backend: config.useGpu ? .gpu : .cpu(),
                    visionBackend: config.visionEnabled ? (config.visionGpu ? .gpu : .cpu()) : nil,
                    audioBackend: config.audioEnabled ? .cpu() : nil,
                    maxNumTokens: Int(config.maxNumTokens),
                    cacheDir: config.cacheDir
                )
                let newEngine = LiteRTLM.Engine(engineConfig: engineConfig)
                // The flag is read once by initialize(), so it is reset right
                // after to keep it from leaking into the next load.
                ExperimentalFlags.optIntoExperimentalAPIs()
                ExperimentalFlags.enableSpeculativeDecoding = config.enableSpeculativeDecoding
                defer { ExperimentalFlags.enableSpeculativeDecoding = nil }
                try await newEngine.initialize()
                setState(engine: newEngine, conversation: nil)
                completion.complete(error: nil)
            } catch {
                completion.complete(error: Self.describe(error))
            }
        }
    }

    func createConversation(config: NativeConversationConfig, completion: NativeCompletion) {
        enqueue { [self] in
            // Never replace a conversation while another stream still runs on it.
            await stopGeneration()
            guard let engine = currentEngine() else {
                completion.complete(error: "Modelo no cargado")
                return
            }
            do {
                let sampler = try SamplerConfig(
                    topK: Int(config.topK),
                    topP: config.topP,
                    temperature: config.temperature
                )
                let history = config.history.map { turn in
                    LiteRTLM.Message(turn.text, role: turn.isUser ? .user : .model)
                }
                let conversationConfig = ConversationConfig(
                    systemMessage: config.systemInstruction.map { LiteRTLM.Message($0, role: .system) },
                    initialMessages: history,
                    samplerConfig: sampler
                )
                // Drop the old conversation first so its KV cache is freed
                // before the new one allocates.
                setState(engine: engine, conversation: nil)
                let newConversation = try await engine.createConversation(with: conversationConfig)
                setState(engine: engine, conversation: newConversation)
                completion.complete(error: nil)
            } catch {
                completion.complete(error: Self.describe(error))
            }
        }
    }

    func sendMessage(
        text: String,
        images: [Data],
        audios: [Data],
        sendThinkingFlag: Bool,
        thinkingFlag: Bool,
        listener: NativeStreamListener
    ) {
        guard let conversation = currentConversation() else {
            listener.onError(message: "Modelo no cargado", cancelled: false)
            return
        }
        var contents: [LiteRTLM.Content] = images.map { .imageData($0) } + audios.map { .audioData($0) }
        if !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            contents.append(.text(text))
        }
        // Must be a real Bool: the context is serialized to JSON for the chat
        // template, and a string "false" would be truthy in Jinja.
        let extraContext: [String: Any]? = sendThinkingFlag ? ["enable_thinking": thinkingFlag] : nil
        let message = LiteRTLM.Message(contents: contents)

        lock.lock()
        cancelRequested = false
        generationId += 1
        let id = generationId
        let task = Task.detached(priority: .userInitiated) { [weak self] in
            do {
                for try await chunk in conversation.sendMessageStream(message, extraContext: extraContext) {
                    listener.onChunk(text: chunk.toString, thought: chunk.channels["thought"])
                }
                self?.finishGeneration(id)
                listener.onDone()
            } catch {
                let cancelled = self?.wasCancelled() ?? true
                self?.finishGeneration(id)
                listener.onError(message: Self.describe(error), cancelled: cancelled)
            }
        }
        generation = task
        lock.unlock()
    }

    /// Only reaches the native side while a stream is running: the Kotlin flow
    /// also calls this when it closes after a normal completion.
    func cancel() {
        lock.lock()
        let conversation = self.conversation
        let running = generation != nil
        if running { cancelRequested = true }
        lock.unlock()
        if running { try? conversation?.cancel() }
    }

    func kvCacheTokenCount() -> Int32 {
        guard let count = try? currentConversation()?.getTokenCount() else { return -1 }
        return Int32(count)
    }

    func unload() {
        cancel()
        // Releasing the references frees the native conversation and engine
        // (the conversation keeps the engine alive until its stream ends).
        setState(engine: nil, conversation: nil)
    }

    // MARK: - Helpers

    private func enqueue(_ operation: @escaping @Sendable () async -> Void) {
        lock.lock()
        let previous = tail
        tail = Task.detached(priority: .userInitiated) {
            await previous?.value
            await operation()
        }
        lock.unlock()
    }

    private func stopGeneration() async {
        cancel()
        lock.lock()
        let task = generation
        lock.unlock()
        await task?.value
    }

    private func finishGeneration(_ id: Int) {
        lock.lock()
        if generationId == id { generation = nil }
        lock.unlock()
    }

    private func setState(engine: LiteRTLM.Engine?, conversation: LiteRTLM.Conversation?) {
        lock.lock()
        self.engine = engine
        self.conversation = conversation
        lock.unlock()
    }

    private func currentEngine() -> LiteRTLM.Engine? {
        lock.lock(); defer { lock.unlock() }
        return engine
    }

    private func currentConversation() -> LiteRTLM.Conversation? {
        lock.lock(); defer { lock.unlock() }
        return conversation
    }

    private func wasCancelled() -> Bool {
        lock.lock(); defer { lock.unlock() }
        return cancelRequested
    }

    /// Extra memory the runtime needs on top of the weights (KV cache, buffers).
    private static let loadHeadroomBytes: UInt64 = 384 * 1024 * 1024

    /// The weights end up resident, so a model needs roughly its file size plus
    /// headroom below the per-process limit. `os_proc_available_memory()` is 0
    /// where it doesn't apply (simulator), and then nothing is checked.
    private static func insufficientMemoryMessage(modelPath: String) -> String? {
        let available = UInt64(os_proc_available_memory())
        guard available > 0,
              let size = (try? FileManager.default.attributesOfItem(atPath: modelPath)[.size]) as? NSNumber
        else { return nil }
        let needed = size.uint64Value + loadHeadroomBytes
        guard needed > available else { return nil }
        let gb = { (bytes: UInt64) in String(format: "%.1f GB", Double(bytes) / 1_073_741_824) }
        print("[LiteRtLlmBridge] not enough memory: needs \(needed), available \(available)")
        return insufficientMemoryText(gb(needed), gb(available))
    }

    private static func describe(_ error: Error) -> String {
        let native = LiteRTLMError.getLastErrorMessage()
        let description = (error as? LocalizedError)?.errorDescription ?? String(describing: error)
        if let native, !native.isEmpty, !description.contains(native) {
            return "\(description): \(native)"
        }
        return description
    }
}

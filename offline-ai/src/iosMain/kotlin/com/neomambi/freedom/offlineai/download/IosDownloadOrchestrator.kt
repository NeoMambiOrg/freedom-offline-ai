// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.download

import com.neomambi.freedom.offlineai.OfflineAi
import com.neomambi.freedom.offlineai.download.DownloadOrchestrator
import com.neomambi.freedom.offlineai.download.ProgressThrottle
import com.neomambi.freedom.offlineai.download.DownloadStatus
import com.neomambi.freedom.offlineai.download.DownloadedModels
import com.neomambi.freedom.offlineai.storage.StorageLocator
import com.neomambi.freedom.offlineai.platform.IosFiles
import com.neomambi.freedom.offlineai.platform.toByteArray
import kotlin.time.Clock
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import platform.CoreCrypto.CC_SHA256_CTX
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.CoreCrypto.CC_SHA256_Final
import platform.CoreCrypto.CC_SHA256_Init
import platform.CoreCrypto.CC_SHA256_Update
import platform.Foundation.NSFileHandle
import platform.Foundation.closeFile
import platform.Foundation.fileHandleForReadingAtPath
import platform.Foundation.readDataOfLength

/**
 * iOS counterpart of the WorkManager-based downloader: the transfer runs in
 * a background URLSession ([NativeDownloadBridge], implemented in Swift; see
 * `ios/BackgroundDownloadBridge.swift` in this repository); this class tracks
 * status, validates the file and hands the model to [store], exactly like
 * `DownloadWorker` does on Android.
 *
 * Create it at launch, before the first frame: background-session events from
 * a previous launch are delivered to the listener it installs on [bridge].
 */
class IosDownloadOrchestrator(
    private val bridge: NativeDownloadBridge,
    private val storage: StorageLocator,
    private val store: DownloadedModelStore,
    private val events: DownloadEventListener = DownloadEventListener.None,
) : DownloadOrchestrator {

    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Metadata(val dtoJson: String, val urlIndex: Int = 0)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val statuses = MutableStateFlow<Map<String, DownloadStatus>>(emptyMap())
    private val rateSamples = mutableMapOf<String, Pair<Long, Long>>()
    private val throttles = mutableMapOf<String, ProgressThrottle>()
    private val cavsJobs = mutableMapOf<String, Job>()

    init {
        bridge.setListener(object : NativeDownloadListener {
            override fun onProgress(modelId: String, metadata: String, bytesDownloaded: Long, totalBytes: Long) {
                handleProgress(modelId, bytesDownloaded, totalBytes)
            }

            override fun onPaused(modelId: String, metadata: String, bytesDownloaded: Long, totalBytes: Long) {
                rateSamples.remove(modelId)
                throttles.remove(modelId)
                set(DownloadStatus.Running(modelId, bytesDownloaded, totalBytes, 0L, 0L, isPaused = true))
                log(DownloadEvent.Type.PAUSED, modelId, "network")
            }

            override fun onFinished(
                modelId: String,
                metadata: String,
                filePath: String?,
                httpStatus: Int,
                error: String?,
                cancelled: Boolean,
            ) {
                rateSamples.remove(modelId)
                throttles.remove(modelId)
                when {
                    cancelled -> {
                        set(DownloadStatus.Cancelled(modelId))
                        log(DownloadEvent.Type.CANCELLED, modelId)
                    }
                    filePath == null && startNextUrl(metadata) -> Unit
                    filePath == null -> {
                        set(DownloadStatus.Failed(modelId, error ?: OfflineAi.strings.downloadFailed))
                        log(DownloadEvent.Type.FAILED, modelId, if (httpStatus != 0) "http_$httpStatus" else "network")
                    }
                    else -> scope.launch { finalize(modelId, metadata, filePath, httpStatus) }
                }
            }
        })
        bridge.reportActiveDownloads()
    }

    override fun enqueue(request: ModelDownloadRequest, authToken: String?) {
        val model = request
        set(DownloadStatus.Enqueued(model.id))
        val finalFile = finalPath(model)
        // Same short-circuit as Android: an intact file from an earlier run is reused.
        if (IosFiles.exists(finalFile) && IosFiles.size(finalFile) == model.sizeBytes && model.sha256 == null) {
            scope.launch {
                persist(model, finalFile)
                set(DownloadStatus.Succeeded(model.id))
            }
            return
        }
        val cavs = DeliveryPlan.routes(model).filterIsInstance<DeliveryRoute.Cavs>().firstOrNull()
        if (cavs != null) {
            pullFromCavs(model, cavs.source, authToken.orEmpty())
        } else {
            startHttps(model, authToken.orEmpty(), urlIndex = 0)
        }
    }

    override fun cancel(modelId: String) {
        cavsJobs.remove(modelId)?.cancel()
        bridge.cancel(modelId)
    }

    /** The HTTPS URLs of [model], primary first; see [DeliveryPlan]. */
    private fun httpsUrls(model: ModelDownloadRequest): List<String> =
        DeliveryPlan.routes(model, cavsAvailable = false).filterIsInstance<DeliveryRoute.Https>().map { it.url }
            .ifEmpty { listOf(model.url) }

    private fun startHttps(model: ModelDownloadRequest, authToken: String, urlIndex: Int) {
        val urls = httpsUrls(model)
        val url = urls[urlIndex.coerceIn(0, urls.lastIndex)]
        bridge.start(
            modelId = model.id,
            url = url,
            // The token belongs to the catalogue's own server, never to a mirror.
            authToken = if (url == model.url) authToken else "",
            metadata = json.encodeToString(
                Metadata.serializer(),
                Metadata(json.encodeToString(ModelDownloadRequest.serializer(), model), urlIndex),
            ),
        )
    }

    /** After a failed HTTPS download, starts the next URL of the same model. True when there was one. */
    private fun startNextUrl(metadata: String): Boolean {
        val meta = runCatching { json.decodeFromString(Metadata.serializer(), metadata) }.getOrNull() ?: return false
        val model = runCatching { json.decodeFromString(ModelDownloadRequest.serializer(), meta.dtoJson) }.getOrNull()
            ?: return false
        if (meta.urlIndex + 1 > httpsUrls(model).lastIndex) return false
        startHttps(model, authToken = "", urlIndex = meta.urlIndex + 1)
        return true
    }

    /**
     * Pulls [model] from its CAVS hub in this process (a background URLSession
     * cannot run it). Network failures are retried once after a pause; any
     * other failure, or a second network failure, falls back to HTTPS.
     */
    private fun pullFromCavs(model: ModelDownloadRequest, source: CavsSource, authToken: String) {
        val delivery = CavsDeliveries.installed ?: return startHttps(model, authToken, 0)
        cavsJobs.remove(model.id)?.cancel()
        val modelDir = IosFiles.ensureDir("${storage.modelsBaseDir()}/${model.id}")
        val workDir = DeliveryPlan.cavsWorkDir(modelDir)
        val target = finalPath(model)
        cavsJobs[model.id] = scope.launch {
            var attempt = 1
            while (true) {
                val job = coroutineContext[Job]
                val listener = object : CavsPullListener {
                    override fun onProgress(writing: Boolean, done: Long, total: Long) {
                        handleProgress(model.id, if (writing) total else done, total)
                    }

                    override fun isCancelled(): Boolean = job?.isActive != true
                }
                val request = CavsPullRequest(source, workDir, target, model.sha256, model.sizeBytes)
                val result = runCatching { delivery.pull(request, listener) }
                    .getOrElse { CavsPullResult(CavsFailure.STORAGE, it.message) }
                when {
                    result.succeeded -> {
                        val ok = runCatching {
                            DownloadedModels.validate(IosFiles.size(target), head(target))?.let { error(it) }
                            IosFiles.excludeFromBackup(target)
                            persist(model, target)
                        }
                        if (ok.isSuccess) {
                            set(DownloadStatus.Succeeded(model.id))
                            log(DownloadEvent.Type.COMPLETED, model.id, "cavs")
                        } else {
                            IosFiles.delete(target)
                            set(DownloadStatus.Failed(model.id, ok.exceptionOrNull()?.message))
                            log(DownloadEvent.Type.FAILED, model.id, "invalid_file")
                        }
                        break
                    }
                    result.failure == CavsFailure.CANCELLED || job?.isActive != true -> {
                        set(DownloadStatus.Cancelled(model.id))
                        log(DownloadEvent.Type.CANCELLED, model.id)
                        break
                    }
                    DeliveryPlan.retryCavs(result.failure!!, attempt) -> {
                        set(DownloadStatus.Running(model.id, 0L, model.sizeBytes, 0L, 0L, isPaused = true))
                        log(DownloadEvent.Type.PAUSED, model.id, "cavs_network")
                        attempt++
                        delay(CAVS_RETRY_DELAY_MS)
                    }
                    else -> {
                        IosFiles.delete(workDir)
                        log(DownloadEvent.Type.PAUSED, model.id, "cavs_${result.failure?.name?.lowercase()}")
                        startHttps(model, authToken, 0)
                        break
                    }
                }
            }
            cavsJobs.remove(model.id)
        }
    }

    override fun observe(modelId: String): Flow<DownloadStatus> =
        statuses.map { it[modelId] ?: DownloadStatus.Idle(modelId) }.distinctUntilChanged()

    override fun observeAll(): Flow<Map<String, DownloadStatus>> = statuses

    private fun set(status: DownloadStatus) {
        statuses.update { it + (status.modelId to status) }
    }

    private fun log(type: DownloadEvent.Type, modelId: String, reason: String? = null) {
        runCatching { events.onEvent(DownloadEvent(type, modelId, reason = reason)) }
    }

    private fun handleProgress(modelId: String, bytes: Long, total: Long) {
        val now = Clock.System.now().toEpochMilliseconds()
        // Fewer, meaningful updates (>= 250 ms and >= 1 %): every model list observes these.
        // A paused download shows up as soon as it moves again.
        val wasPaused = (statuses.value[modelId] as? DownloadStatus.Running)?.isPaused == true
        val throttle = throttles.getOrPut(modelId) { ProgressThrottle() }
        if (!throttle.shouldEmit(now, bytes, total) && !wasPaused) return
        val (lastBytes, lastTime) = rateSamples[modelId] ?: (bytes to now)
        val previous = statuses.value[modelId] as? DownloadStatus.Running
        // Smooth the rate over >= 1s windows; per-callback deltas are too jumpy.
        val rate = if (now - lastTime >= 1_000) {
            rateSamples[modelId] = bytes to now
            ((bytes - lastBytes) * 1000L) / (now - lastTime)
        } else {
            if (modelId !in rateSamples) rateSamples[modelId] = bytes to now
            previous?.rateBps ?: 0L
        }
        val eta = if (rate > 0 && total > 0) ((total - bytes) * 1000L) / rate else 0L
        set(DownloadStatus.Running(modelId, bytes, total, rate, eta))
    }

    private suspend fun finalize(modelId: String, metadata: String, filePath: String, httpStatus: Int) {
        val result = runCatching {
            val dto = json.decodeFromString(ModelDownloadRequest.serializer(), json.decodeFromString(Metadata.serializer(), metadata).dtoJson)
            if (httpStatus != 0 && httpStatus !in 200..206) error("HTTP $httpStatus")
            val length = IosFiles.size(filePath)
            if (dto.sizeBytes > 0 && length != dto.sizeBytes && dto.sha256 == null) {
                // The catalog size may be stale when the file is updated upstream;
                // the content checks below still guard against error pages.
                println("[IosDownloadOrchestrator] size differs from catalog: $length vs ${dto.sizeBytes}")
            }
            dto.sha256?.let { expected ->
                if (!sha256(filePath).equals(expected, ignoreCase = true)) error("SHA-256 mismatch")
            }
            DownloadedModels.validate(length, head(filePath))?.let { error(it) }
            val target = finalPath(dto)
            IosFiles.move(filePath, target).getOrThrow()
            IosFiles.excludeFromBackup(target)
            persist(dto, target)
        }
        result.onSuccess {
            set(DownloadStatus.Succeeded(modelId))
            log(DownloadEvent.Type.COMPLETED, modelId)
        }
            .onFailure {
                IosFiles.delete(filePath)
                set(DownloadStatus.Failed(modelId, it.message ?: OfflineAi.strings.downloadFailed))
                log(DownloadEvent.Type.FAILED, modelId, "invalid_file")
            }
    }

    private suspend fun persist(dto: ModelDownloadRequest, path: String) {
        val info = DownloadedModels.toModelInfo(dto, path, IosFiles.size(path), Clock.System.now().toEpochMilliseconds())
        store.onModelDownloaded(info)
    }

    private fun finalPath(dto: ModelDownloadRequest): String =
        "${IosFiles.ensureDir("${storage.modelsBaseDir()}/${dto.id}")}/${dto.fileName}"

    private fun head(path: String): ByteArray {
        val handle = NSFileHandle.fileHandleForReadingAtPath(path) ?: return ByteArray(0)
        return try {
            autoreleasepool { handle.readDataOfLength(DownloadedModels.SNIFF_BYTES.toULong()).toByteArray() }
        } finally {
            handle.closeFile()
        }
    }

    private fun sha256(path: String): String = memScoped {
        val ctx = alloc<CC_SHA256_CTX>()
        CC_SHA256_Init(ctx.ptr)
        val handle = NSFileHandle.fileHandleForReadingAtPath(path) ?: error(OfflineAi.strings.fileReadFailed)
        try {
            while (true) {
                val read = autoreleasepool {
                    val chunk = handle.readDataOfLength(HASH_CHUNK_BYTES)
                    if (chunk.length > 0u) CC_SHA256_Update(ctx.ptr, chunk.bytes, chunk.length.toUInt())
                    chunk.length.toLong()
                }
                if (read <= 0L) break
            }
        } finally {
            handle.closeFile()
        }
        val digest = allocArray<UByteVar>(CC_SHA256_DIGEST_LENGTH)
        CC_SHA256_Final(digest, ctx.ptr)
        (0 until CC_SHA256_DIGEST_LENGTH).joinToString("") { digest[it].toString(16).padStart(2, '0') }
    }

    private companion object {
        val HASH_CHUNK_BYTES: ULong = 4UL * 1024UL * 1024UL
        const val CAVS_RETRY_DELAY_MS = 15_000L
    }
}

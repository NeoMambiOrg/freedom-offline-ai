// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC
//
// Portions of this file may be adapted from Google AI Edge Gallery
// (https://github.com/google-ai-edge/gallery), Copyright 2025-2026 Google LLC,
// licensed under the Apache License, Version 2.0. Modified by Neo Mambi, LLC:
// rewritten for Kotlin Multiplatform (Android and iOS). See NOTICE.

package com.neomambi.freedom.offlineai.download

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.neomambi.freedom.offlineai.download.DownloadOrchestrator
import com.neomambi.freedom.offlineai.download.DownloadedModels
import com.neomambi.freedom.offlineai.download.DownloadStatus
import com.neomambi.freedom.offlineai.storage.StorageLocator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * WorkManager-based [DownloadOrchestrator]: downloads survive the app going to
 * the background, show a progress notification and resume from the partial
 * file after network drops.
 *
 * Create it once, in `Application.onCreate` (or eagerly in your DI graph),
 * so a download that WorkManager resumes after the process was killed finds
 * its [store] and [events]. The default WorkManager initializer is enough; a
 * custom `WorkerFactory` must fall back to the default for [DownloadWorker].
 *
 * @param store receives each model once its file is complete and validated.
 * @param events optional analytics/logging hook.
 * @param httpClient Ktor client used for transfers; it must have [HttpTimeout] installed.
 */
class AndroidDownloadOrchestrator(
    context: Context,
    private val storage: StorageLocator,
    store: DownloadedModelStore,
    events: DownloadEventListener = DownloadEventListener.None,
    httpClient: HttpClient = HttpClient(OkHttp) { install(HttpTimeout) },
) : DownloadOrchestrator {

    private val workManager = WorkManager.getInstance(context)

    init {
        DownloadWorker.dependencies = DownloadWorker.Dependencies(httpClient, store, events)
    }

    override fun enqueue(request: ModelDownloadRequest, authToken: String?) {
        val model = request
        val data: Data = workDataOf(
            DownloadKeys.INPUT_MODEL_DTO_JSON to DownloadWorker.json.encodeToString(ModelDownloadRequest.serializer(), model),
            DownloadKeys.INPUT_DOWNLOAD_URL to model.url,
            DownloadKeys.INPUT_AUTH_TOKEN to authToken.orEmpty(),
            DownloadKeys.INPUT_TARGET_DIR to storage.modelsBaseDir(),
        )
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(data)
            .setConstraints(constraints)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            // A network error pauses the download (Result.retry): it resumes
            // from the partial file as soon as the network constraint holds.
            .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.SECONDS)
            .addTag(DownloadKeys.sizeTag(model.sizeBytes))
            .addTag(DownloadKeys.WORK_TAG)
            .addTag(model.id)
            .build()
        workManager.enqueueUniqueWork(
            DownloadKeys.uniqueWorkName(model.id),
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    override fun cancel(modelId: String) {
        workManager.cancelUniqueWork(DownloadKeys.uniqueWorkName(modelId))
    }

    override fun observe(modelId: String): Flow<DownloadStatus> {
        return workManager.getWorkInfosForUniqueWorkFlow(DownloadKeys.uniqueWorkName(modelId))
            .map { infos -> mapInfos(modelId, infos) }
            .distinctUntilChanged()
            .flowOn(Dispatchers.IO)
    }

    override fun observeAll(): Flow<Map<String, DownloadStatus>> {
        return workManager.getWorkInfosByTagFlow(DownloadKeys.WORK_TAG)
            .map { infos ->
                infos.mapNotNull { info ->
                    val modelId = info.tags.firstOrNull {
                        it != DownloadKeys.WORK_TAG && !it.startsWith("androidx.work.") && !DownloadKeys.isSizeTag(it)
                    } ?: return@mapNotNull null
                    modelId to mapSingle(modelId, info)
                }.toMap()
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.IO)
    }

    private fun pausedStatus(modelId: String, info: WorkInfo): DownloadStatus {
        val partial = File(storage.modelsBaseDir(), modelId)
            .listFiles { f -> f.name.endsWith(DownloadKeys.TMP_FILE_SUFFIX) }
            ?.maxOfOrNull { it.length() } ?: 0L
        val total = info.tags.firstNotNullOfOrNull { DownloadKeys.sizeFromTag(it) } ?: 0L
        return DownloadStatus.Running(
            modelId = modelId,
            bytesDownloaded = partial,
            totalBytes = total,
            rateBps = 0L,
            etaMs = 0L,
            isPaused = true,
        )
    }

    private fun mapInfos(modelId: String, infos: List<WorkInfo>): DownloadStatus {
        val info = infos.firstOrNull() ?: return DownloadStatus.Idle(modelId)
        return mapSingle(modelId, info)
    }

    private fun mapSingle(modelId: String, info: WorkInfo): DownloadStatus = when (info.state) {
        // Enqueued again after running: paused by a network error, waiting
        // for the network. Show how far it got instead of "queued".
        WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED ->
            if (info.runAttemptCount > 0) pausedStatus(modelId, info) else DownloadStatus.Enqueued(modelId)
        WorkInfo.State.RUNNING -> {
            val progress = info.progress
            DownloadStatus.Running(
                modelId = modelId,
                bytesDownloaded = progress.getLong(DownloadKeys.PROGRESS_BYTES_DOWNLOADED, 0L),
                totalBytes = progress.getLong(DownloadKeys.PROGRESS_TOTAL_BYTES, 0L),
                rateBps = progress.getLong(DownloadKeys.PROGRESS_RATE_BPS, 0L),
                etaMs = progress.getLong(DownloadKeys.PROGRESS_ETA_MS, 0L),
            )
        }
        WorkInfo.State.SUCCEEDED -> DownloadStatus.Succeeded(modelId)
        WorkInfo.State.FAILED -> DownloadStatus.Failed(modelId, info.outputData.getString(DownloadKeys.OUTPUT_ERROR_MESSAGE))
        WorkInfo.State.CANCELLED -> DownloadStatus.Cancelled(modelId)
    }
}

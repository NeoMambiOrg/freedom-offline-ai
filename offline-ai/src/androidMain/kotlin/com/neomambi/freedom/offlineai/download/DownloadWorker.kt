// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC
//
// Portions of this file may be adapted from Google AI Edge Gallery
// (https://github.com/google-ai-edge/gallery), Copyright 2025-2026 Google LLC,
// licensed under the Apache License, Version 2.0. Modified by Neo Mambi, LLC:
// rewritten for Kotlin Multiplatform (Android and iOS). See NOTICE.

package com.neomambi.freedom.offlineai.download

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.neomambi.freedom.offlineai.download.DownloadOutcome
import com.neomambi.freedom.offlineai.download.DownloadOutcomes
import com.neomambi.freedom.offlineai.download.DownloadedModels
import com.neomambi.freedom.offlineai.download.ProgressThrottle
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.ServiceLoader
import com.neomambi.freedom.offlineai.OfflineAi
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest

/** Runs one model download for [AndroidDownloadOrchestrator]. Not meant to be enqueued directly. */
class DownloadWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

    /** What the worker needs from the app; set by [AndroidDownloadOrchestrator]. */
    internal class Dependencies(
        val httpClient: HttpClient,
        val store: DownloadedModelStore,
        val events: DownloadEventListener,
    )

    private lateinit var deps: Dependencies
    private val httpClient: HttpClient get() = deps.httpClient
    private val strings get() = OfflineAi.strings

    override suspend fun doWork(): Result {
        // The process may have been restarted by WorkManager before the app
        // created its orchestrator: try again shortly instead of failing.
        deps = dependencies ?: return Result.retry()
        val dtoJson = inputData.getString(DownloadKeys.INPUT_MODEL_DTO_JSON)
            ?: return failure("Download request missing")
        val downloadUrl = inputData.getString(DownloadKeys.INPUT_DOWNLOAD_URL)
            ?: return failure("Download URL missing")
        val authToken = inputData.getString(DownloadKeys.INPUT_AUTH_TOKEN).orEmpty()
        val baseDir = inputData.getString(DownloadKeys.INPUT_TARGET_DIR)
            ?: return failure("Target dir missing")

        val model = runCatching { json.decodeFromString(ModelDownloadRequest.serializer(), dtoJson) }
            .getOrElse { return failure("Bad download request: ${it.message}") }

        val modelDir = File(baseDir, model.id).apply { mkdirs() }
        val finalFile = File(modelDir, model.fileName)
        val tmpFile = File(modelDir, model.fileName + DownloadKeys.TMP_FILE_SUFFIX)

        if (finalFile.exists() && finalFile.length() == model.sizeBytes && model.sha256 == null) {
            persistModel(model, finalFile)
            return successOf(model.id)
        }

        try {
            setForeground(makeForegroundInfo(model.name, 0L, model.sizeBytes))
        } catch (_: Throwable) { /* ignore foreground errors when no notification permission */ }

        // CAVS first (only when a CAVS implementation is installed and no plain
        // HTTPS download was already half done), then each HTTPS URL in turn.
        val routes = DeliveryPlan.routes(model, cavsAvailable = cavsDelivery() != null)
        val cavsRoute = routes.filterIsInstance<DeliveryRoute.Cavs>().firstOrNull()
        val httpsPartial = tmpFile.exists() && tmpFile.length() > 0L
        if (cavsRoute != null && !httpsPartial && runAttemptCount < DeliveryPlan.MAX_CAVS_NETWORK_ATTEMPTS) {
            pullFromCavs(model, cavsRoute.source, modelDir, finalFile)?.let { return it }
        } else if (cavsRoute != null) {
            // Not using the hub this time: drop what an earlier attempt left.
            File(DeliveryPlan.cavsWorkDir(modelDir.absolutePath)).deleteRecursively()
        }

        val urls = routes.filterIsInstance<DeliveryRoute.Https>().map { it.url }.ifEmpty { listOf(downloadUrl) }
        for ((index, url) in urls.withIndex()) {
            val hasNext = index < urls.lastIndex
            // The token belongs to the catalogue's own server, never to a mirror.
            val token = if (url == downloadUrl) authToken else ""
            httpsAttempt(model, url, token, tmpFile, finalFile, hasNext)?.let { return it }
        }
        return failure(strings.downloadFailed, model, "no_source")
    }

    /**
     * Pulls [model] from its CAVS hub. Returns the worker result when the
     * pull settled the download (success, a retry, or a cancellation), or
     * null to go on with HTTPS.
     */
    private suspend fun pullFromCavs(
        model: ModelDownloadRequest,
        source: CavsSource,
        modelDir: File,
        finalFile: File,
    ): Result? {
        val delivery = cavsDelivery() ?: return null
        val workDir = File(DeliveryPlan.cavsWorkDir(modelDir.absolutePath))
        val throttle = ProgressThrottle(minIntervalMs = EMIT_INTERVAL_MS, minFraction = 0.01)
        var lastBytes = 0L
        var lastTime = System.currentTimeMillis()
        val listener = object : CavsPullListener {
            override fun onProgress(writing: Boolean, done: Long, total: Long) {
                val shown = if (writing) total else done
                val now = System.currentTimeMillis()
                if (!throttle.shouldEmit(now, shown, total)) return
                val rate = if (writing) 0L else ((shown - lastBytes).coerceAtLeast(0L) * 1000L) / (now - lastTime).coerceAtLeast(1L)
                val eta = if (rate > 0 && total > 0) ((total - shown) * 1000L) / rate else 0L
                lastBytes = shown
                lastTime = now
                setProgressAsync(workDataOf(
                    DownloadKeys.PROGRESS_MODEL_ID to model.id,
                    DownloadKeys.PROGRESS_BYTES_DOWNLOADED to shown,
                    DownloadKeys.PROGRESS_TOTAL_BYTES to total,
                    DownloadKeys.PROGRESS_RATE_BPS to rate,
                    DownloadKeys.PROGRESS_ETA_MS to eta,
                ))
                runCatching { setForegroundAsync(makeForegroundInfo(model.name, shown, total)) }
            }

            override fun isCancelled(): Boolean = isStopped
        }
        val request = CavsPullRequest(
            source = source,
            workDir = workDir.absolutePath,
            destFile = finalFile.absolutePath,
            expectedSha256 = model.sha256,
            expectedSize = model.sizeBytes,
        )
        val result = withContext(Dispatchers.IO) {
            runCatching { delivery.pull(request, listener) }
                .getOrElse { CavsPullResult(CavsFailure.STORAGE, it.message) }
        }
        if (result.succeeded) {
            validateDownloadedFile(finalFile)?.let { reason ->
                finalFile.delete()
                return failure(reason, model, "invalid_file")
            }
            persistModel(model, finalFile)
            cancelEndNotification(model.id)
            logOutcome(DownloadEvent.Type.COMPLETED, model, "cavs")
            return successOf(model.id)
        }
        return when (result.failure) {
            CavsFailure.CANCELLED -> {
                // Stopped by WorkManager (cancelled, or the network constraint
                // no longer holds): the work repository stays for the next run.
                val reason = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) stopReason else null
                if (reason == WorkInfo.STOP_REASON_CONSTRAINT_CONNECTIVITY) {
                    notifyEnd(DownloadOutcome.PAUSED, model)
                    logOutcome(DownloadEvent.Type.PAUSED, model, "connectivity")
                    Result.retry()
                } else {
                    logOutcome(DownloadEvent.Type.CANCELLED, model)
                    failure(strings.downloadFailed)
                }
            }
            CavsFailure.NETWORK -> if (DeliveryPlan.retryCavs(CavsFailure.NETWORK, runAttemptCount + 1)) {
                notifyEnd(DownloadOutcome.PAUSED, model)
                logOutcome(DownloadEvent.Type.PAUSED, model, "cavs_network")
                Result.retry()
            } else {
                workDir.deleteRecursively()
                null
            }
            else -> {
                // Not found, integrity, storage or space: HTTPS takes over now.
                workDir.deleteRecursively()
                logOutcome(DownloadEvent.Type.PAUSED, model, "cavs_${result.failure?.name?.lowercase()}")
                null
            }
        }
    }

    /**
     * One plain HTTPS attempt from [downloadUrl]. Returns null when the server
     * answered with an error status and [hasNext] says another URL can be tried.
     */
    private suspend fun httpsAttempt(
        model: ModelDownloadRequest,
        downloadUrl: String,
        authToken: String,
        tmpFile: File,
        finalFile: File,
        hasNext: Boolean,
    ): Result? {
        val existingBytes = if (tmpFile.exists()) tmpFile.length() else 0L

        return try {
            httpClient.prepareGet(downloadUrl) {
                timeout {
                    requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                    socketTimeoutMillis = 120_000
                }
                if (existingBytes > 0) header(HttpHeaders.Range, "bytes=$existingBytes-")
                if (authToken.isNotBlank()) header(HttpHeaders.Authorization, "Bearer $authToken")
            }.execute { response ->
                val statusCode = response.status.value
                if (statusCode !in 200..206) {
                    if (hasNext) return@execute null
                    return@execute failure("HTTP $statusCode: ${response.status.description}", model, "http_$statusCode")
                }
                val contentLength = response.headers[HttpHeaders.ContentLength]?.toLongOrNull() ?: 0L
                val totalBytes = if (statusCode == 206) existingBytes + contentLength
                else contentLength.takeIf { it > 0 } ?: model.sizeBytes
                val openMode = if (statusCode == 206 && existingBytes > 0) "rwd" else "rw"
                val raf = RandomAccessFile(tmpFile, openMode).apply {
                    if (statusCode == 206 && existingBytes > 0) seek(existingBytes) else setLength(0)
                }

                val channel: ByteReadChannel = response.bodyAsChannel()
                val buffer = ByteArray(BUFFER_SIZE)
                var copied = if (statusCode == 206) existingBytes else 0L
                // Fewer, meaningful updates (>= 250 ms and >= 1 %): each one
                // replaces the WorkInfo that every model list observes.
                val throttle = ProgressThrottle(minIntervalMs = EMIT_INTERVAL_MS, minFraction = 0.01)
                throttle.shouldEmit(System.currentTimeMillis(), copied, totalBytes)
                var lastBytes = copied
                var lastTime = System.currentTimeMillis()

                raf.use {
                    while (true) {
                        val read = channel.readAvailable(buffer, 0, buffer.size)
                        if (read == -1) break
                        if (read == 0) continue
                        it.write(buffer, 0, read)
                        copied += read
                        val now = System.currentTimeMillis()
                        if (throttle.shouldEmit(now, copied, totalBytes)) {
                            val deltaBytes = copied - lastBytes
                            val deltaTime = (now - lastTime).coerceAtLeast(1L)
                            val rate = (deltaBytes * 1000L) / deltaTime
                            val remaining = if (rate > 0 && totalBytes > 0) ((totalBytes - copied) * 1000L) / rate else 0L
                            setProgress(workDataOf(
                                DownloadKeys.PROGRESS_MODEL_ID to model.id,
                                DownloadKeys.PROGRESS_BYTES_DOWNLOADED to copied,
                                DownloadKeys.PROGRESS_TOTAL_BYTES to totalBytes,
                                DownloadKeys.PROGRESS_RATE_BPS to rate,
                                DownloadKeys.PROGRESS_ETA_MS to remaining,
                            ))
                            try {
                                setForeground(makeForegroundInfo(model.name, copied, totalBytes))
                            } catch (_: Throwable) { /* ignore */ }
                            lastBytes = copied
                            lastTime = now
                        }
                    }
                }

                val expectedBytes = when {
                    totalBytes > 0L -> totalBytes
                    model.sizeBytes > 0L -> model.sizeBytes
                    else -> 0L
                }
                if (expectedBytes > 0L && copied < expectedBytes) {
                    // Classified as a network interruption: paused and resumed.
                    throw IncompleteDownloadException(strings.downloadIncomplete(copied, expectedBytes))
                }
                if (expectedBytes > 0L && copied != expectedBytes) {
                    return@execute failure(
                        strings.downloadIncomplete(copied, expectedBytes),
                        model,
                        "size_mismatch",
                    )
                }

                if (model.sha256 != null) {
                    val actual = computeSha256(tmpFile)
                    if (!actual.equals(model.sha256, ignoreCase = true)) {
                        tmpFile.delete()
                        return@execute failure("SHA-256 mismatch", model, "sha256")
                    }
                }

                // Sanity-check the bytes before promoting to final (HTML error
                // pages, Git LFS pointers) — see [DownloadedModels.validate].
                validateDownloadedFile(tmpFile)?.let { reason ->
                    tmpFile.delete()
                    return@execute failure(reason, model, "invalid_file")
                }

                if (finalFile.exists()) finalFile.delete()
                if (!tmpFile.renameTo(finalFile)) {
                    return@execute failure(strings.downloadRenameFailed, model, "rename")
                }

                persistModel(model, finalFile)
                cancelEndNotification(model.id)
                logOutcome(DownloadEvent.Type.COMPLETED, model)
                successOf(model.id)
            }
        } catch (ce: CancellationException) {
            // Leave tmp file in place to allow resume. A stop for lost
            // connectivity is a pause: WorkManager reruns the worker once the
            // network is back and it resumes from the tmp file.
            // The stop reason only exists since Android 12 (API 31).
            val reason = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) stopReason else null
            if (reason == WorkInfo.STOP_REASON_CONSTRAINT_CONNECTIVITY) {
                notifyEnd(DownloadOutcome.PAUSED, model)
                logOutcome(DownloadEvent.Type.PAUSED, model, "connectivity")
            } else if (reason == WorkInfo.STOP_REASON_CANCELLED_BY_APP) {
                logOutcome(DownloadEvent.Type.CANCELLED, model)
            }
            throw ce
        } catch (t: Throwable) {
            val partial = if (tmpFile.exists()) tmpFile.length() else 0L
            when (DownloadOutcomes.classify(false, isTransientNetworkError(t), partial, runAttemptCount)) {
                DownloadOutcome.PAUSED -> {
                    notifyEnd(DownloadOutcome.PAUSED, model)
                    logOutcome(DownloadEvent.Type.PAUSED, model, t.javaClass.simpleName)
                    Result.retry()
                }
                else -> failure(t.message ?: strings.downloadFailed, model, t.javaClass.simpleName)
            }
        }
    }

    /**
     * Connection problems that leave the partial file usable: timeouts, DNS,
     * resets, a stream closed early. Disk errors are not, nor HTTP errors
     * (those never reach here as exceptions).
     */
    private fun isTransientNetworkError(t: Throwable): Boolean {
        if (t is IncompleteDownloadException) return true
        if (t !is IOException || t is FileNotFoundException) return false
        val msg = t.message.orEmpty()
        return !msg.contains("ENOSPC") && !msg.contains("No space left", ignoreCase = true)
    }

    private fun logOutcome(type: DownloadEvent.Type, model: ModelDownloadRequest, reason: String? = null) {
        runCatching { deps.events.onEvent(DownloadEvent(type, model.id, model.name, reason?.take(100))) }
    }

    /**
     * Tells the user how a download ended when they are not looking at the app
     * (in the app the model list already shows it).
     */
    private fun notifyEnd(outcome: DownloadOutcome, model: ModelDownloadRequest) {
        if (outcome == DownloadOutcome.CANCELLED || isAppInForeground()) return
        val (title, text) = when (outcome) {
            DownloadOutcome.PAUSED -> strings.downloadPausedTitle to strings.downloadPausedText(model.name)
            else -> strings.downloadFailedTitle to strings.downloadFailedText(model.name)
        }
        val nm = NotificationManagerCompat.from(applicationContext)
        if (!nm.areNotificationsEnabled()) return
        ensureChannel(applicationContext)
        val launch = applicationContext.packageManager.getLaunchIntentForPackage(applicationContext.packageName)
        val content = launch?.let {
            PendingIntent.getActivity(
                applicationContext, 0, it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        val notification = NotificationCompat.Builder(applicationContext, DownloadKeys.NOTIFICATION_CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(
                if (outcome == DownloadOutcome.PAUSED) android.R.drawable.stat_sys_download_done
                else android.R.drawable.stat_notify_error,
            )
            .setContentIntent(content)
            .setAutoCancel(true)
            .build()
        try {
            nm.notify(endNotificationId(model.id), notification)
        } catch (_: SecurityException) { /* permission revoked meanwhile */ }
    }

    private fun cancelEndNotification(modelId: String) {
        NotificationManagerCompat.from(applicationContext).cancel(endNotificationId(modelId))
    }

    private fun endNotificationId(modelId: String) = (DownloadKeys.UNIQUE_PREFIX + "end_" + modelId).hashCode()

    private fun isAppInForeground(): Boolean {
        val state = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(state)
        return state.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    /** The server closed the connection before sending every byte. */
    private class IncompleteDownloadException(message: String) : IOException(message)

    private suspend fun persistModel(request: ModelDownloadRequest, file: File) {
        val info = DownloadedModels.toModelInfo(request, file.absolutePath, file.length(), System.currentTimeMillis())
        deps.store.onModelDownloaded(info)
    }

    private fun successOf(modelId: String): Result =
        Result.success(workDataOf(DownloadKeys.OUTPUT_MODEL_ID to modelId))

    private fun failure(message: String): Result =
        Result.failure(workDataOf(DownloadKeys.OUTPUT_ERROR_MESSAGE to message))

    /** A download of [model] that ended for good: notified and logged as a failure. */
    private fun failure(message: String, model: ModelDownloadRequest, errorType: String): Result {
        notifyEnd(DownloadOutcome.FAILED, model)
        logOutcome(DownloadEvent.Type.FAILED, model, errorType)
        return failure(message)
    }

    private fun makeForegroundInfo(modelName: String, copied: Long, total: Long): ForegroundInfo {
        ensureChannel(applicationContext)
        val percent = if (total > 0) ((copied * 100) / total).toInt().coerceIn(0, 100) else 0
        val notification: Notification = NotificationCompat.Builder(applicationContext, DownloadKeys.NOTIFICATION_CHANNEL_ID)
            .setContentTitle(strings.downloadInProgress)
            .setContentText(modelName)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, percent, total <= 0)
            .build()
        val id = (DownloadKeys.UNIQUE_PREFIX + modelName).hashCode()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ForegroundInfo(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(id, notification)
        }
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(DownloadKeys.NOTIFICATION_CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        DownloadKeys.NOTIFICATION_CHANNEL_ID,
                        strings.downloadNotificationChannel,
                        NotificationManager.IMPORTANCE_LOW,
                    ),
                )
            }
        }
    }

    private fun validateDownloadedFile(file: File): String? {
        val head = ByteArray(DownloadedModels.SNIFF_BYTES)
        val read = file.inputStream().use { it.read(head) }
        return DownloadedModels.validate(file.length(), head.copyOf(read.coerceAtLeast(0)))
    }

    private fun computeSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                md.update(buf, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        @Volatile
        internal var dependencies: Dependencies? = null

        /**
         * The installed [CavsDelivery]: the one passed to [CavsDeliveries.install],
         * or else the first found through `ServiceLoader` (the optional
         * `offline-ai-cavs` artifact registers itself there).
         */
        internal fun cavsDelivery(): CavsDelivery? {
            CavsDeliveries.installed?.let { return it }
            val found = runCatching {
                ServiceLoader.load(CavsDelivery::class.java, CavsDelivery::class.java.classLoader).firstOrNull()
            }.getOrNull()
            if (found != null) CavsDeliveries.install(found)
            return found
        }

        internal val json = Json { ignoreUnknownKeys = true }

        private const val BUFFER_SIZE = 64 * 1024
        private const val EMIT_INTERVAL_MS = 250L
    }
}

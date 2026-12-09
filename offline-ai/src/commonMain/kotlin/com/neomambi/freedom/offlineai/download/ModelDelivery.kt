// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.download

import kotlinx.serialization.Serializable

/**
 * Where a model lives in a CAVS DB model hub (see `docs/MODEL_HUB_API.md`).
 *
 * A model fetched this way arrives as content-addressed chunks: only the ones
 * the device lacks are transferred, each verified on arrival, and an
 * interrupted download continues where it stopped.
 */
@Serializable
data class CavsSource(
    /** The hub, e.g. `https://models.neomambi.com`. */
    val hub: String,
    /** CAVS DB namespace, e.g. `iachat`. */
    val namespace: String,
    /** CAVS DB key, e.g. `models/gemma-4-E2B-it.litertlm`. */
    val key: String,
    /** Object version; null takes the latest. */
    val version: Long? = null,
)

/** One way of getting a model file, in the order [DeliveryPlan.routes] tries them. */
sealed interface DeliveryRoute {
    /** Pull from a CAVS DB hub through the installed [CavsDelivery]. */
    data class Cavs(val source: CavsSource) : DeliveryRoute

    /** Plain HTTPS download, resumed with `Range` requests. */
    data class Https(val url: String) : DeliveryRoute
}

/** Decides how a [ModelDownloadRequest] is fetched. */
object DeliveryPlan {

    /**
     * CAVS first when the request names a hub and a [CavsDelivery] is
     * installed, then [ModelDownloadRequest.url], then each mirror. Duplicate
     * URLs are dropped.
     */
    fun routes(request: ModelDownloadRequest, cavsAvailable: Boolean = CavsDeliveries.installed != null): List<DeliveryRoute> {
        val out = mutableListOf<DeliveryRoute>()
        val cavs = request.cavs
        if (cavs != null && cavsAvailable && request.cavsUsable()) out += DeliveryRoute.Cavs(cavs)
        (listOf(request.url) + request.mirrors)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .forEach { out += DeliveryRoute.Https(it) }
        return out
    }

    /**
     * Whether a failed CAVS pull should be retried later (same route) instead
     * of falling back to HTTPS now: only network problems, and only for the
     * first [MAX_CAVS_NETWORK_ATTEMPTS] attempts.
     */
    fun retryCavs(failure: CavsFailure, attempt: Int): Boolean =
        failure == CavsFailure.NETWORK && attempt < MAX_CAVS_NETWORK_ATTEMPTS

    /** Directory of the work repository of a CAVS pull, inside the model's own directory. */
    fun cavsWorkDir(modelDir: String): String = "${modelDir.trimEnd('/')}/$CAVS_WORK_DIR"

    const val CAVS_WORK_DIR = ".cavs"
    const val MAX_CAVS_NETWORK_ATTEMPTS = 2

    private fun ModelDownloadRequest.cavsUsable(): Boolean {
        val hub = cavs?.hub ?: return false
        return (hub.startsWith("https://", ignoreCase = true) || hub.startsWith("http://", ignoreCase = true)) &&
            cavs.key.isNotBlank() && cavs.namespace.isNotBlank()
    }
}

/** Why a CAVS pull failed; decides between retrying, falling back and giving up. */
enum class CavsFailure {
    /** Hub unreachable or erroring; what arrived is kept for the next attempt. */
    NETWORK,

    /** The hub does not have this model or version: use HTTPS. */
    NOT_FOUND,

    /** Size or checksum mismatch, or a bad chunk: the partial data is dropped; use HTTPS. */
    INTEGRITY,

    /** Local disk or repository error: use HTTPS. */
    STORAGE,

    /** Not enough free space for the work repository plus the file: use HTTPS (needs less). */
    NO_SPACE,

    /** Stopped by the caller. */
    CANCELLED,
}

/** A model file to pull from a hub; built by the downloaders from a [ModelDownloadRequest]. */
data class CavsPullRequest(
    val source: CavsSource,
    /** Work repository directory (kept between attempts, deleted on success). */
    val workDir: String,
    /** Final path of the model file. */
    val destFile: String,
    val expectedSha256: String?,
    /** 0 skips the size check. */
    val expectedSize: Long,
)

/** Progress and cancellation for a running [CavsDelivery.pull]. */
interface CavsPullListener {
    /**
     * [writing] is false while chunks arrive ([done] counts the file bytes
     * already on the device) and true while the file is written out.
     */
    fun onProgress(writing: Boolean, done: Long, total: Long)

    /** Polled between chunks; returning true stops the pull, keeping what arrived. */
    fun isCancelled(): Boolean
}

/** Result of [CavsDelivery.pull]. [failure] is null on success. */
data class CavsPullResult(
    val failure: CavsFailure? = null,
    val message: String? = null,
    val sizeBytes: Long = 0,
    val sha256: String? = null,
    /** Bytes that crossed the network. */
    val bytesFetched: Long = 0,
    /** Chunks found from an earlier, interrupted attempt. */
    val chunksReused: Long = 0,
) {
    val succeeded: Boolean get() = failure == null
}

/**
 * Pulls a model from a CAVS DB hub. The SDK does not ship an implementation:
 * the optional `com.neomambi.freedom:offline-ai-cavs` artifact provides one
 * (Android: found automatically through `ServiceLoader`; iOS: install the
 * Swift bridge with [CavsDeliveries.install]). Without it every model is
 * downloaded over plain HTTPS.
 *
 * [pull] blocks; the downloaders call it from a background thread. It must
 * not throw: failures are reported in [CavsPullResult.failure].
 */
interface CavsDelivery {
    fun pull(request: CavsPullRequest, listener: CavsPullListener): CavsPullResult
}

/** The installed [CavsDelivery], if any. */
object CavsDeliveries {
    var installed: CavsDelivery? = null
        private set

    fun install(delivery: CavsDelivery?) {
        installed = delivery
    }
}

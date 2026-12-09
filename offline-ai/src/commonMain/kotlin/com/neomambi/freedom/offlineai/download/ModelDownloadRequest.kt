// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.download

import com.neomambi.freedom.offlineai.model.ModelBackend
import com.neomambi.freedom.offlineai.model.SamplerDefaults
import kotlinx.serialization.Serializable

/**
 * A model to download. [url] must be absolute (see [DownloadedModels.resolveUrl]
 * for catalogues that list relative paths). The file is saved as
 * `<modelsBaseDir>/<id>/<fileName>`; when [sha256] is set the download is
 * rejected unless the file matches it.
 *
 * Delivery order (see [DeliveryPlan]): [cavs] when set and a [CavsDelivery]
 * is installed, then [url], then each of [mirrors].
 */
@Serializable
data class ModelDownloadRequest(
    val id: String,
    val name: String,
    val fileName: String,
    val url: String,
    val version: String = "1.0.0",
    val sizeBytes: Long = 0,
    val sha256: String? = null,
    val backend: ModelBackend = ModelBackend.CPU,
    val maxNumTokens: Int = 4096,
    val sampler: SamplerDefaults = SamplerDefaults(),
    val supportImage: Boolean = false,
    val supportAudio: Boolean = false,
    val description: String? = null,
    val license: String? = null,
    /** CAVS DB hub location of the same file; optional. */
    val cavs: CavsSource? = null,
    /** HTTPS URLs of the same file tried after [url] fails, in order. */
    val mirrors: List<String> = emptyList(),
)

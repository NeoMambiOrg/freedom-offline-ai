// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.model

import kotlinx.serialization.Serializable

/** Where a model on the device came from. */
enum class ModelSource { DOWNLOAD, IMPORT }

/** Hardware the model runs on. GPU loads fall back to CPU when the GPU rejects the model. */
@Serializable
enum class ModelBackend { CPU, GPU }

/** Default sampling parameters of a model. */
@Serializable
data class SamplerDefaults(
    val topK: Int = 40,
    val topP: Float = 0.95f,
    val temperature: Float = 0.8f,
)

/** A model file available on the device, ready to be loaded by an [com.neomambi.freedom.offlineai.inference.InferenceEngine]. */
data class ModelInfo(
    val id: String,
    val name: String,
    val version: String,
    val fileName: String,
    val localPath: String,
    val sizeBytes: Long,
    val source: ModelSource,
    val sha256: String? = null,
    val backend: ModelBackend = ModelBackend.CPU,
    val maxNumTokens: Int = 20_000,
    val sampler: SamplerDefaults = SamplerDefaults(),
    val supportImage: Boolean = false,
    val supportAudio: Boolean = false,
    val description: String? = null,
    val license: String? = null,
    val createdAt: Long,
)

// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC
//
// Portions of this file may be adapted from Google AI Edge Gallery
// (https://github.com/google-ai-edge/gallery), Copyright 2025-2026 Google LLC,
// licensed under the Apache License, Version 2.0. Modified by Neo Mambi, LLC:
// rewritten for Kotlin Multiplatform (Android and iOS). See NOTICE.

package com.neomambi.freedom.offlineai.inference

import com.neomambi.freedom.offlineai.model.ModelBackend

/**
 * Some GPUs reject a model at load time ("Some ops are not accelerated",
 * "GPU accelerator is not supported on this device"). Like AI Edge Gallery
 * 1.0.23, a failed GPU load is retried once on the CPU, except when retrying
 * cannot help: a cancelled load, a missing file or a model that doesn't fit in
 * memory (the CPU needs the same memory).
 */
object BackendFallback {

    // Matched case-insensitively against the error text. Spanish phrases are
    // kept because native bridges may report errors in the app's language.
    private val NON_RETRYABLE = listOf(
        "cancel",
        "not found",
        "no encontrado",
        "out of memory",
        "not enough memory",
        "insufficient memory",
        "memoria suficiente",
    )

    fun shouldRetryOnCpu(requested: ModelBackend, error: String?): Boolean {
        if (requested != ModelBackend.GPU) return false
        val message = error?.lowercase() ?: return true
        return NON_RETRYABLE.none { message.contains(it) }
    }
}

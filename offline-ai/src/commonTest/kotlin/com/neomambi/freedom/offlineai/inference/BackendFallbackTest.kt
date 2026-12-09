// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.inference

import com.neomambi.freedom.offlineai.model.ModelBackend
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BackendFallbackTest {
    @Test
    fun gpuRejectionsRetryOnCpu() {
        assertTrue(BackendFallback.shouldRetryOnCpu(ModelBackend.GPU, "Some ops are not accelerated"))
        assertTrue(BackendFallback.shouldRetryOnCpu(ModelBackend.GPU, "GPU accelerator is not supported on this device"))
        assertTrue(BackendFallback.shouldRetryOnCpu(ModelBackend.GPU, null))
    }

    @Test
    fun cpuLoadsAndHopelessErrorsDoNotRetry() {
        assertFalse(BackendFallback.shouldRetryOnCpu(ModelBackend.CPU, "Some ops are not accelerated"))
        assertFalse(BackendFallback.shouldRetryOnCpu(ModelBackend.GPU, "Carga cancelada por el usuario"))
        assertFalse(BackendFallback.shouldRetryOnCpu(ModelBackend.GPU, "Archivo del modelo no encontrado: /x"))
        assertFalse(BackendFallback.shouldRetryOnCpu(ModelBackend.GPU, "Este dispositivo no tiene memoria suficiente para este modelo"))
    }
}

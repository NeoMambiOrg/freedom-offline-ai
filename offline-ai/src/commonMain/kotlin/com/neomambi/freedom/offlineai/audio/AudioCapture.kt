// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.audio

data class RecordedAudio(val wavBytes: ByteArray, val durationMs: Long)

interface AudioCapture {
    fun hasPermission(): Boolean
    suspend fun startAndCapture(): Result<RecordedAudio>
    fun stop()
    fun isRecording(): Boolean
}

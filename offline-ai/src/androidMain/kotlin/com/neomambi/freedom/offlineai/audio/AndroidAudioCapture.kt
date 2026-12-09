// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.audio

import com.neomambi.freedom.offlineai.audio.AudioCapture
import com.neomambi.freedom.offlineai.audio.RecordedAudio

class AndroidAudioCapture(
    private val recorder: WavRecorder,
) : AudioCapture {
    override fun hasPermission(): Boolean = recorder.hasMicPermission()
    override fun isRecording(): Boolean = recorder.isRecording()
    override fun stop() = recorder.stop()
    override suspend fun startAndCapture(): Result<RecordedAudio> {
        val started = System.currentTimeMillis()
        return recorder.record().map { wav ->
            RecordedAudio(wav, durationMs = (System.currentTimeMillis() - started).coerceAtLeast(0))
        }
    }
}

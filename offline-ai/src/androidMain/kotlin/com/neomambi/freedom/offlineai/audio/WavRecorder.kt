// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.audio

import com.neomambi.freedom.offlineai.OfflineAi
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

class WavRecorder(private val context: Context) {

    private val sampleRate = 16_000
    private val channelConfig = AudioFormat.CHANNEL_IN_MONO
    private val audioFormat = AudioFormat.ENCODING_PCM_16BIT
    private val maxDurationMs = 30_000L

    @Volatile private var stopRequested = false
    @Volatile private var recording = false

    fun stop() {
        stopRequested = true
    }

    fun isRecording(): Boolean = recording

    fun hasMicPermission(): Boolean = ContextCompat.checkSelfPermission(
        context, Manifest.permission.RECORD_AUDIO,
    ) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    suspend fun record(): Result<ByteArray> = withContext(Dispatchers.IO) {
        if (!hasMicPermission()) {
            return@withContext Result.failure(SecurityException(OfflineAi.strings.microphonePermissionMissing))
        }
        runCatching {
            val minBuffer = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat)
            val bufferSize = (minBuffer * 4).coerceAtLeast(8192)
            val recorder = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                channelConfig,
                audioFormat,
                bufferSize,
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                error("AudioRecord no se pudo inicializar")
            }
            val pcm = ByteArrayOutputStream()
            stopRequested = false
            recording = true
            recorder.startRecording()
            try {
                val buffer = ByteArray(bufferSize)
                val startTime = System.currentTimeMillis()
                while (!stopRequested && (System.currentTimeMillis() - startTime) < maxDurationMs) {
                    val read = recorder.read(buffer, 0, buffer.size)
                    if (read > 0) pcm.write(buffer, 0, read)
                }
            } finally {
                recorder.stop()
                recorder.release()
                recording = false
            }
            wrapAsWav(pcm.toByteArray(), sampleRate, channels = 1, bitsPerSample = 16)
        }
    }

    private fun wrapAsWav(pcm: ByteArray, sampleRate: Int, channels: Int, bitsPerSample: Int): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val dataSize = pcm.size
        val totalSize = 36 + dataSize
        val out = ByteArrayOutputStream(44 + dataSize)
        // RIFF header
        out.write("RIFF".toByteArray())
        out.writeIntLE(totalSize)
        out.write("WAVE".toByteArray())
        // fmt chunk
        out.write("fmt ".toByteArray())
        out.writeIntLE(16)               // PCM chunk size
        out.writeShortLE(1)              // PCM format
        out.writeShortLE(channels)
        out.writeIntLE(sampleRate)
        out.writeIntLE(byteRate)
        out.writeShortLE(blockAlign)
        out.writeShortLE(bitsPerSample)
        // data chunk
        out.write("data".toByteArray())
        out.writeIntLE(dataSize)
        out.write(pcm)
        return out.toByteArray()
    }

    private fun ByteArrayOutputStream.writeIntLE(value: Int) {
        write(value and 0xff)
        write((value shr 8) and 0xff)
        write((value shr 16) and 0xff)
        write((value shr 24) and 0xff)
    }

    private fun ByteArrayOutputStream.writeShortLE(value: Int) {
        write(value and 0xff)
        write((value shr 8) and 0xff)
    }
}

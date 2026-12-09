// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai.audio

import com.neomambi.freedom.offlineai.OfflineAi
import com.neomambi.freedom.offlineai.audio.AudioCapture
import com.neomambi.freedom.offlineai.audio.RecordedAudio
import com.neomambi.freedom.offlineai.platform.IosFiles
import kotlin.time.Clock
import kotlinx.coroutines.delay
import platform.AVFAudio.AVAudioApplication
import platform.AVFAudio.AVAudioApplicationRecordPermissionGranted
import platform.AVFAudio.AVAudioRecorder
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryOptionDefaultToSpeaker
import platform.AVFAudio.AVAudioSessionCategoryPlayAndRecord
import platform.AVFAudio.AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
import platform.AVFAudio.AVFormatIDKey
import platform.AVFAudio.AVLinearPCMBitDepthKey
import platform.AVFAudio.AVLinearPCMIsBigEndianKey
import platform.AVFAudio.AVLinearPCMIsFloatKey
import platform.AVFAudio.AVNumberOfChannelsKey
import platform.AVFAudio.AVSampleRateKey
import platform.AVFAudio.inputAvailable
import platform.AVFAudio.setActive
import platform.CoreAudioTypes.kAudioFormatLinearPCM
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.Foundation.NSError
import platform.Foundation.NSNumber
import platform.Foundation.NSURL

/**
 * Records 16 kHz mono 16-bit PCM into a `.wav` file — the same format the
 * Android WavRecorder produces and the one LiteRT-LM's audio encoder expects.
 */
class IosAudioCapture : AudioCapture {

    private var recorder: AVAudioRecorder? = null
    private var stopRequested = false

    override fun hasPermission(): Boolean =
        AVAudioApplication.sharedInstance.recordPermission == AVAudioApplicationRecordPermissionGranted

    override fun isRecording(): Boolean = recorder?.isRecording() == true

    override fun stop() {
        stopRequested = true
    }

    override suspend fun startAndCapture(): Result<RecordedAudio> {
        if (!hasPermission()) return Result.failure(IllegalStateException(OfflineAi.strings.microphonePermissionMissing))
        return runCatching {
            val session = AVAudioSession.sharedInstance()
            nsTry("configurar el audio") { err ->
                session.setCategory(
                    AVAudioSessionCategoryPlayAndRecord,
                    withOptions = AVAudioSessionCategoryOptionDefaultToSpeaker,
                    error = err,
                )
            }
            nsTry(OfflineAi.strings.activateMicrophone) { err -> session.setActive(true, error = err) }
            check(session.inputAvailable) { OfflineAi.strings.microphoneUnavailable }
            val path = "${IosFiles.tmpDir}/rec_${Clock.System.now().toEpochMilliseconds()}.wav"
            // Values must arrive as NSNumber: a Kotlin UInt would be boxed as a
            // Kotlin object and AVAudioRecorder would reject the settings.
            val settings = mapOf<Any?, Any?>(
                AVFormatIDKey to NSNumber(unsignedInt = kAudioFormatLinearPCM),
                AVSampleRateKey to SAMPLE_RATE,
                AVNumberOfChannelsKey to 1,
                AVLinearPCMBitDepthKey to 16,
                AVLinearPCMIsBigEndianKey to false,
                AVLinearPCMIsFloatKey to false,
            )
            val rec = memScoped {
                val err = alloc<ObjCObjectVar<NSError?>>()
                AVAudioRecorder(uRL = NSURL.fileURLWithPath(path), settings = settings, error = err.ptr).takeIf { err.value == null }
                    ?: error(OfflineAi.strings.recordingStartFailed(err.value?.localizedDescription))
            }
            check(rec.prepareToRecord() && rec.record()) { OfflineAi.strings.recordingStartFailed }
            recorder = rec
            stopRequested = false
            val started = Clock.System.now().toEpochMilliseconds()
            try {
                while (!stopRequested && Clock.System.now().toEpochMilliseconds() - started < MAX_DURATION_MS) {
                    delay(50)
                }
            } finally {
                rec.stop()
                recorder = null
                session.setActive(false, withOptions = AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation, error = null)
            }
            val durationMs = Clock.System.now().toEpochMilliseconds() - started
            val bytes = IosFiles.readBytes(path)
            IosFiles.delete(path)
            RecordedAudio(bytes, durationMs.coerceAtLeast(0))
        }
    }

    /** Runs an NSError-reporting call and turns a failure into an exception with iOS's reason. */
    private fun nsTry(action: String, call: (kotlinx.cinterop.CPointer<ObjCObjectVar<NSError?>>) -> Boolean) = memScoped {
        val err = alloc<ObjCObjectVar<NSError?>>()
        if (!call(err.ptr)) error(OfflineAi.strings.audioActionFailed(action, err.value?.localizedDescription))
    }

    private companion object {
        const val SAMPLE_RATE = 16_000.0
        const val MAX_DURATION_MS = 30_000L
    }
}

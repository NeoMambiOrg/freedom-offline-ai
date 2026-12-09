// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

package com.neomambi.freedom.offlineai

/**
 * Every user-facing message the SDK produces (errors surfaced through
 * [com.neomambi.freedom.offlineai.inference.EngineState.Error], download
 * failures, notifications…). The defaults are English; an app shows its own
 * language by subclassing this and passing the instance to [OfflineAi.strings]
 * before creating any SDK component.
 *
 * ```kotlin
 * object SpanishStrings : OfflineAiStrings() {
 *     override val downloadFailed = "La descarga falló"
 * }
 * OfflineAi.strings = SpanishStrings
 * ```
 */
public open class OfflineAiStrings {

    // Inference
    public open fun modelFileNotFound(path: String): String = "Model file not found: $path"
    public open val modelLoadFailed: String = "Could not load the model"
    public open val conversationResetFailed: String = "Could not restart the conversation"
    public open val inferenceFailed: String = "Inference error"
    public open val inferenceStartFailed: String = "Could not start inference"
    public open val outdatedModel: String =
        "This model was downloaded for an older version of the app and is no longer compatible. " +
            "Delete it and download it again."

    // Downloads
    public open val downloadNotificationChannel: String = "Model downloads"
    public open val downloadInProgress: String = "Downloading model"
    public open val downloadFailed: String = "Download failed"
    public open val downloadPausedTitle: String = "Download paused"
    public open fun downloadPausedText(modelName: String): String =
        "$modelName will keep downloading when the connection is back."
    public open val downloadFailedTitle: String = "Download failed"
    public open fun downloadFailedText(modelName: String): String =
        "Could not download $modelName. Open the app to try again."
    public open fun downloadIncomplete(copied: Long, expected: Long): String =
        "Incomplete download: $copied/$expected bytes. Try again to resume."
    public open val downloadRenameFailed: String = "Could not rename the downloaded file"
    public open fun downloadTooSmall(length: Long): String =
        "The downloaded file is too small ($length bytes). The server may have returned an error instead of the model. Try again."
    public open val downloadEmpty: String = "The downloaded file is empty. Try again."
    public open val downloadHtmlPage: String =
        "The download returned an HTML page instead of the model. Check that the model is still published and try again."
    public open val downloadLfsPointer: String =
        "The server returned a Git LFS pointer instead of the model. The file may have moved or require authentication."
    public open val fileReadFailed: String = "Could not read the file"

    // Import and files
    public open val importSourceOpenFailed: String = "Could not open the source file"
    public open val importTargetCreateFailed: String = "Could not create the destination file"
    public open val unknownError: String = "Unknown error"
    public open val fileMoveFailed: String = "Could not move the file"
    public open fun fileReadFailed(path: String): String = "Could not read $path"
    public open fun fileWriteFailed(path: String): String = "Could not write $path"

    /** Appended to text cut by [com.neomambi.freedom.offlineai.document] extractors (it reaches the model, not only the user). */
    public open fun pdfTruncated(maxChars: Int): String = "\n\n[…PDF truncated after $maxChars characters…]"

    // Audio capture
    public open val microphonePermissionMissing: String = "Microphone permission not granted"
    public open val microphoneUnavailable: String = "No microphone is available on this device."
    public open val recordingStartFailed: String = "Could not start recording"
    public open fun recordingStartFailed(detail: String?): String =
        if (detail.isNullOrBlank()) recordingStartFailed else "$recordingStartFailed: $detail"
    public open val activateMicrophone: String = "activate the microphone"
    public open fun audioActionFailed(action: String, detail: String?): String =
        "Could not $action: ${detail ?: unknownError}"

    // Document search
    public open fun embedderModelMissing(filesDir: String): String =
        "Embedding model not found. Put a .tflite file in assets/embeddings/embedder.tflite " +
            "or $filesDir/embeddings/embedder.tflite"
}

/** Process-wide SDK configuration. Set it once at start-up, before creating any SDK component. */
public object OfflineAi {
    /** Messages shown to users; replace with a translated [OfflineAiStrings] subclass. */
    public var strings: OfflineAiStrings = OfflineAiStrings()
}

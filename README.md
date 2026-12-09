# Freedom Offline AI SDK

Run large language models **on the phone**, with no server and no internet
connection after the model is downloaded. A Kotlin Multiplatform library for
Android and iOS, built on Google's [LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM)
runtime.

It powers [IA Chat](https://github.com/NeoMambiOrg/ia-chat), Neo Mambí's
private AI assistant made for people in Cuba, where data is expensive, the
connection is unreliable and many services are blocked. Conversations never
leave the device.

[![CI](https://github.com/NeoMambiOrg/freedom-offline-ai/actions/workflows/ci.yml/badge.svg)](https://github.com/NeoMambiOrg/freedom-offline-ai/actions/workflows/ci.yml)
[![License: Apache-2.0](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)

## Features

- **Inference** — one `InferenceEngine` API on both platforms: streaming
  replies, image and audio input for multimodal models, "thinking" mode,
  multi-token prediction (speculative decoding), conversation history,
  KV-cache token count to compact long chats, cancellable loads, and automatic
  fallback from GPU to CPU when a device's GPU rejects a model.
- **Model downloads** that survive the app going to the background and resume
  after network drops (WorkManager on Android, background `URLSession` on iOS),
  with SHA-256 verification and detection of HTML error pages or Git LFS
  pointers saved in place of a model.
- **Model import** from the system file picker, so models can be shared
  phone-to-phone (Bluetooth, USB, SD card) without any download.
- **Local document search (RAG)** building blocks: on-device text embeddings
  (MediaPipe on Android, Apple NaturalLanguage on iOS), chunking, cosine
  similarity and PDF text extraction.
- **Audio capture** as 16 kHz mono WAV for audio-capable models, and a
  **memory monitor** for app and device RAM.
- **Every user-facing message is translatable** (`OfflineAiStrings`).

No analytics, no telemetry, no network calls except the model downloads you
start.

## Installation

Releases are published as a Maven repository on GitHub Pages. In
`settings.gradle.kts`:

```kotlin
dependencyResolutionManagement {
    repositories {
        maven("https://neomambiorg.github.io/freedom-offline-ai/maven") {
            mavenContent { includeGroup("com.neomambi.freedom") }
        }
        google()
        mavenCentral()
    }
}
```

In the shared module of your Kotlin Multiplatform project:

```kotlin
kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation("com.neomambi.freedom:offline-ai:0.2.0")
        }
    }
}
```

Targets: Android (minSdk 24) and iOS (`iosArm64`, `iosSimulatorArm64`).
Built with Kotlin 2.4.

### iOS setup

LiteRT-LM's iOS API is Swift-only, so two small Swift classes connect it to
the Kotlin code. Copy them from [`ios/`](ios) into your Xcode target and:

1. Add the Swift package `https://github.com/google-ai-edge/LiteRT-LM`
   (product `LiteRTLM`) to the app target. Tested with 0.18.1.
2. Export the SDK from your shared framework so Swift sees its interfaces:

   ```kotlin
   iosTarget.binaries.framework {
       baseName = "Shared"
       export("com.neomambi.freedom:offline-ai:0.2.0")
   }
   // and declare the dependency with api(...) instead of implementation(...)
   ```

3. In the Swift files, replace `import ComposeApp` with your framework's name.
4. Create the bridges at launch and pass them to the Kotlin side (see
   [Usage](#usage)). For background downloads, also forward
   `application(_:handleEventsForBackgroundURLSession:completionHandler:)` to
   `BackgroundDownloadBridge.shared` as shown in [`ios/README.md`](ios/README.md).

### Android setup

The library's manifest adds `INTERNET`, `FOREGROUND_SERVICE` and
`FOREGROUND_SERVICE_DATA_SYNC`. Add `POST_NOTIFICATIONS` (download progress)
and `RECORD_AUDIO` (only if you use `AudioCapture`) to your app's manifest and
request them at runtime. Call `PdfTextExtractor.init(context)` once if you
extract text from PDFs.

## Usage

### Load a model and chat

```kotlin
// Android
val engine: InferenceEngine = LiteRtInferenceEngine(applicationContext)
// iOS (Kotlin side), with the Swift LiteRtLlmBridge created at launch
val engine: InferenceEngine = IosInferenceEngine(llmBridge)

engine.load(model, supportImage = false, supportAudio = false).getOrThrow()
engine.resetConversation(systemInstruction = "You are a helpful assistant.")

engine.generate("What is the capital of Cuba?").collect { chunk ->
    print(chunk.deltaText)
    if (chunk.errorMessage != null) println("\nError: ${chunk.errorMessage}")
}

engine.unload()
```

`model` is a `ModelInfo` pointing at a `.litertlm` file on the device: one you
downloaded with a `DownloadOrchestrator`, imported with a `ModelImporter`, or
built yourself:

```kotlin
val model = ModelInfo(
    id = "gemma-4-e2b",
    name = "Gemma 4 E2B",
    version = "1",
    fileName = "gemma-4-E2B-it.litertlm",
    localPath = "/path/to/gemma-4-E2B-it.litertlm",
    sizeBytes = file.length(),
    source = ModelSource.IMPORT,
    backend = ModelBackend.GPU, // falls back to CPU if the GPU refuses it
    createdAt = System.currentTimeMillis(),
)
```

Observe `engine.state` (`Idle`, `Loading`, `Ready`, `Error`) to drive your UI.

### Download a model

```kotlin
// Android: create it once, in Application.onCreate, so downloads that
// WorkManager resumes after a restart find the store.
val downloads: DownloadOrchestrator = AndroidDownloadOrchestrator(
    context = applicationContext,
    storage = AndroidStorageLocator(applicationContext),
    store = DownloadedModelStore { model -> myDatabase.save(model) },
    events = DownloadEventListener { event -> log(event) }, // optional
)

downloads.enqueue(
    ModelDownloadRequest(
        id = "gemma-4-e2b",
        name = "Gemma 4 E2B",
        fileName = "gemma-4-E2B-it.litertlm",
        url = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/6e5c4f1e395deb959c494953478fa5cec4b8008f/gemma-4-E2B-it.litertlm",
        sizeBytes = 2_588_147_712,
        supportImage = true,
        supportAudio = true,
    ),
)

downloads.observe("gemma-4-e2b").collect { status ->
    when (status) {
        is DownloadStatus.Running -> showProgress(status.bytesDownloaded, status.totalBytes, status.isPaused)
        is DownloadStatus.Succeeded -> showReady()
        is DownloadStatus.Failed -> showError(status.message)
        else -> Unit
    }
}
```

On iOS use `IosDownloadOrchestrator(bridge = BackgroundDownloadBridge.shared,
storage = IosStorageLocator(), store = …)`. The SDK does not include a model
catalogue: your app decides which models to offer and where they come from.

### Faster, resumable downloads from a CAVS DB hub

A request can also name a [CAVS DB](docs/MODEL_DELIVERY.md) model hub
(`cavs = CavsSource(hub, namespace, key, version)`) and fallback URLs
(`mirrors`). With the optional `com.neomambi.freedom:offline-ai-cavs` artifact
installed, the model then arrives as verified chunks: an interrupted download
continues where it stopped and an update transfers only what changed. Without
it, or if the hub fails, the same request is downloaded over HTTPS.

Neo Mambí runs a public hub with the models IA Chat offers; anyone can use it,
no key needed: see [docs/MODEL_HUB_API.md](docs/MODEL_HUB_API.md).

### Search your documents

```kotlin
val embedder: TextEmbedder = MediaPipeTextEmbedder(context) // or NaturalLanguageTextEmbedder()
embedder.ensureLoaded().getOrThrow()
val chunks = DocumentChunker.chunk(text)
val vectors = chunks.map { embedder.embed(it).getOrThrow() }
val query = embedder.embed("When is the meeting?").getOrThrow()
val best = chunks.zip(vectors).maxBy { (_, v) -> VectorMath.cosineSimilarity(query, v) }.first
engine.generate("Using this context:\n$best\n\nAnswer: When is the meeting?")
```

On Android, `MediaPipeTextEmbedder` needs a MediaPipe text-embedding
`.tflite` model in `assets/embeddings/embedder.tflite` or
`<filesDir>/embeddings/embedder.tflite`; none is bundled.

### Translate messages

```kotlin
object SpanishStrings : OfflineAiStrings() {
    override val modelLoadFailed = "Error al cargar el modelo"
    override fun downloadPausedText(modelName: String) =
        "$modelName seguirá descargándose cuando vuelva la conexión."
    // …
}
OfflineAi.strings = SpanishStrings // before creating any SDK component
```

## Architecture

```
offline-ai/src/
├── commonMain   model/       ModelInfo, ModelBackend, SamplerDefaults
│                inference/   InferenceEngine, EngineState, TokenChunk, BackendFallback
│                download/    DownloadOrchestrator, ModelDownloadRequest, DownloadStatus,
│                             DownloadedModelStore, DownloadEventListener, DownloadedModels
│                storage/     StorageLocator, ModelImporter
│                rag/         TextEmbedder, DocumentChunker, VectorMath
│                audio/       AudioCapture
│                metrics/     MemoryMonitor
│                OfflineAiStrings, OfflineAi
├── androidMain  LiteRtInferenceEngine, AndroidDownloadOrchestrator (WorkManager),
│                AndroidStorageLocator, SafImporter, MediaPipeTextEmbedder,
│                PdfTextExtractor (PdfBox-Android), AndroidAudioCapture, AndroidMemoryMonitor
└── iosMain      IosInferenceEngine + NativeLlmBridge, IosDownloadOrchestrator +
                 NativeDownloadBridge, IosStorageLocator, IosModelImporter,
                 NaturalLanguageTextEmbedder, PdfTextExtractor (PDFKit),
                 IosAudioCapture, IosMemoryMonitor, IosFiles
ios/             Swift implementations of the two native bridges
```

The SDK has no dependency-injection framework and no global state besides
`OfflineAi.strings`: construct the classes you need and wire them into your
own DI.

## Building from source

Requirements: JDK 21 (Gradle downloads it if missing), the Android SDK
(`ANDROID_HOME` or `local.properties`), and Xcode 16+ on macOS for the iOS
targets.

```bash
./gradlew :offline-ai:allTests                          # JVM host tests + iOS simulator tests
./gradlew :offline-ai:assemble                          # all targets
./gradlew :offline-ai:publishToMavenLocal               # try it in your app via mavenLocal()
./gradlew :offline-ai:publishAllPublicationsToPagesRepository   # Maven layout in offline-ai/build/maven
```

To work on the SDK and an app at the same time, use a Gradle composite build
in the app: `includeBuild("../freedom-offline-ai")`. IA Chat does this with
`-PfreedomOfflineAi.local=true`.

## Privacy and security

- Prompts, answers, documents and audio are processed on the device only.
- The SDK makes network requests only to the URLs you pass to a
  `DownloadOrchestrator`, plus an optional bearer token you provide.
- Downloaded models are excluded from iCloud backups on iOS.
- Models are executable-like inputs to a native runtime: only load files from
  sources you trust and verify `sha256` when you know it.

Report vulnerabilities privately; see [SECURITY.md](SECURITY.md).

## Models and their terms

The SDK contains **no model weights**. Each model you download or import keeps
its own licence and acceptable-use terms (for example Gemma, Qwen or DeepSeek
models). See [MODEL_TERMS.md](MODEL_TERMS.md).

## Credits

This SDK grew out of a Kotlin Multiplatform port of
[Google AI Edge Gallery](https://github.com/google-ai-edge/gallery)
(Apache-2.0). The LiteRT-LM engine integration, the background downloader and
the GPU→CPU fallback are adapted from it; see [NOTICE](NOTICE). Thanks to the
Google AI Edge team for publishing it, and to the LiteRT-LM, MediaPipe and
PdfBox-Android projects. Google does not sponsor or endorse this project.

## Contributing

Contributions are welcome. Read [CONTRIBUTING.md](CONTRIBUTING.md) and the
[Code of Conduct](CODE_OF_CONDUCT.md). Commits must be signed off (DCO).

## License

Copyright 2025-2026 Neo Mambi, LLC. Licensed under the
[Apache License, Version 2.0](LICENSE). Third-party components:
[THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).

Maintainer: OrelvisL &lt;orelvis15@gmail.com&gt; — Neo Mambí, https://neomambi.com

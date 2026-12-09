# Third-party software

The Freedom Offline AI SDK is Apache-2.0. It contains code adapted from one
upstream project and depends on the libraries below, which are **not** copied
into this repository; Gradle (and, on iOS, Swift Package Manager in your app)
downloads them under their own licences. Apps that ship the SDK must ship the
notices of these components too.

## Adapted code

| Project | Licence | What was adapted |
|---|---|---|
| [Google AI Edge Gallery](https://github.com/google-ai-edge/gallery) (Copyright 2025-2026 Google LLC) | Apache-2.0 | LiteRT-LM engine integration, background download worker, GPU→CPU fallback; see [NOTICE](NOTICE) |

## Runtime dependencies

| Component | Platforms | Licence | Notes |
|---|---|---|---|
| [LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM) `com.google.ai.edge.litertlm:litertlm-android` 0.18.1 / Swift package 0.18.1 | Android, iOS (app-side) | Apache-2.0 | Native binaries include third-party components; their notices are inside the AAR (`THIRD_PARTY_NOTICE.txt`) and the iOS xcframework (`third_party_licenses.bundle`) |
| TensorFlow Lite in Google Play services `play-services-tflite-java`, `play-services-tflite-gpu` 16.5.0 | Android | Android Software Development Kit License (proprietary) | GPU delegate initialisation |
| [MediaPipe Tasks Text](https://github.com/google-ai-edge/mediapipe) `com.google.mediapipe:tasks-text` 1.1.1 | Android | Apache-2.0 | Text embeddings; bundled component notices in `META-INF/NOTICE` |
| [PdfBox-Android](https://github.com/TomRoush/PdfBox-Android) `com.tom-roush:pdfbox-android` 2.0.27.0 | Android | Apache-2.0 (with NOTICE); bundled Liberation Sans font under SIL OFL-1.1 | PDF text extraction |
| AndroidX Core, WorkManager, DocumentFile | Android | Apache-2.0 | |
| [Ktor](https://github.com/ktorio/ktor) client core + OkHttp engine 3.6.0, [OkHttp](https://github.com/square/okhttp) | Android | Apache-2.0 | Downloads |
| [kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines) 1.11.0, [kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization) 1.11.0, Kotlin standard library 2.4.21 | All | Apache-2.0 | |
| Apple frameworks (Foundation, NaturalLanguage, PDFKit, AVFoundation, CoreCrypto) | iOS | Apple SDK terms | System frameworks, not redistributed |

The full dependency tree with licences can be printed with
`./gradlew :offline-ai:dependencies`. Release artifacts list every dependency
with its licence in the published POM and Gradle module metadata.

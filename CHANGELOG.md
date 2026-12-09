# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses
[Semantic Versioning](https://semver.org/). Until 1.0.0 the public API may
change between minor versions.

## [Unreleased]

## [0.1.0] - 2026-12-09

First public release, extracted from the Neo Mambí IA Chat app.

### Added

- `InferenceEngine` API with LiteRT-LM implementations for Android
  (`LiteRtInferenceEngine`) and iOS (`IosInferenceEngine` + Swift
  `NativeLlmBridge`): streaming generation, image and audio input, thinking
  mode, multi-token prediction, conversation history, KV-cache token count,
  cancellable loads and automatic GPU→CPU fallback (`BackendFallback`).
- Background model downloads that resume after network drops:
  `AndroidDownloadOrchestrator` (WorkManager) and `IosDownloadOrchestrator`
  (background `URLSession` + Swift `NativeDownloadBridge`), SHA-256 check and
  rejection of HTML pages and Git LFS pointers saved as models.
- Model import from the system file picker (`SafImporter`, `IosModelImporter`)
  and per-platform storage locations (`StorageLocator`).
- Local document search building blocks: `TextEmbedder` (MediaPipe on
  Android, Apple NaturalLanguage on iOS), `DocumentChunker`, `VectorMath`,
  and `PdfTextExtractor`.
- `AudioCapture` (16 kHz mono WAV for audio-capable models) and
  `MemoryMonitor` (app and device memory).
- `OfflineAiStrings` to translate every user-facing message.
- Reference Swift bridges in `ios/`.

[Unreleased]: https://github.com/NeoMambiOrg/freedom-offline-ai/compare/v0.1.0...HEAD
[0.1.0]: https://github.com/NeoMambiOrg/freedom-offline-ai/releases/tag/v0.1.0

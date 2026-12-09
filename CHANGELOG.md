# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses
[Semantic Versioning](https://semver.org/). Until 1.0.0 the public API may
change between minor versions.

## [Unreleased]

## [0.2.0] - 2026-12-10

### Added

- Model delivery from a CAVS DB model hub: `ModelDownloadRequest.cavs`
  (`CavsSource`), the `CavsDelivery` interface and `CavsDeliveries` registry,
  and `DeliveryPlan`, which orders the routes CAVS → `url` → `mirrors`. The
  CAVS client is the optional artifact `com.neomambi.freedom:offline-ai-cavs`
  (found through `ServiceLoader` on Android; a Swift bridge on iOS). Network
  failures retry the hub twice, any other failure falls back to HTTPS at once.
- `ModelDownloadRequest.mirrors`: HTTPS URLs tried after `url` answers with an
  error status. The auth token is only sent to `url`.
- `docs/MODEL_DELIVERY.md` and `docs/MODEL_HUB_API.md` (the public API of Neo
  Mambí's model hub: catalogue, direct HTTPS download, CAVS sync).

### Fixed

- Android: `observeAll()` could attribute a download to the worker's class
  name (a tag WorkManager adds to every request) instead of its model, so
  lists showed no progress. Requests now carry a `model_id:` tag.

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

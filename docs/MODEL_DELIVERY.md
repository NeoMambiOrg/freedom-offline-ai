<!-- SPDX-License-Identifier: Apache-2.0 -->
# Model delivery

`DownloadOrchestrator` can fetch one model file from several places. Each
`ModelDownloadRequest` says where the file is; `DeliveryPlan.routes()` turns
that into an ordered list, and the downloader tries them until one works.

| Order | Route | Used when |
|---|---|---|
| 1 | **CAVS DB hub** (`request.cavs`) | The request names a hub **and** a `CavsDelivery` is installed. |
| 2 | **HTTPS** (`request.url`) | Always. Resumed with `Range` after network drops. |
| 3… | **Mirrors** (`request.mirrors`) | The previous URL answered with an error status. |

Whatever the route, the file is checked before it is handed to your
`DownloadedModelStore`: its size, its SHA-256 when `request.sha256` is set,
and that it is not an HTML error page or a Git LFS pointer.

## Why a CAVS DB hub

A model is several gigabytes, and the people this SDK is built for often pay for
every megabyte or lose the connection halfway. A [CAVS DB](MODEL_HUB_API.md#3-cavs-sync)
hub serves a model as content-defined chunks:

- every chunk is verified (BLAKE3) as it arrives;
- an interrupted download keeps what arrived, across attempts and app restarts,
  and the next attempt asks only for what is missing;
- a new version of a model transfers only the chunks that changed.

## Enabling it

The SDK itself has no CAVS client; without one, everything goes over HTTPS.
The client is the optional artifact `com.neomambi.freedom:offline-ai-cavs`:
a prebuilt native library (Apache-2.0; its source is not public) plus a small
adapter.

**Android** — add the artifact; the downloader finds it through `ServiceLoader`:

```kotlin
dependencies {
    implementation("com.neomambi.freedom:offline-ai:0.2.0")
    implementation("com.neomambi.freedom:offline-ai-cavs:0.2.0")
}
```

It brings `liboffline_ai_cavs.so` for `arm64-v8a`, `armeabi-v7a` and `x86_64`
(16 KB page aligned) and JNA. To install it explicitly instead:
`CavsDeliveries.install(UniffiCavsDelivery())`.

**iOS** — add the Swift package from the release
(`OfflineAiCavsFFI.xcframework.zip` plus the generated Swift bindings; see
[`ios/README.md`](../ios/README.md)) and a bridge that implements the Kotlin
`CavsDelivery` protocol, then install it before the first download:

```swift
CavsDeliveries.shared.install(delivery: CavsDeliveryBridge())
```

[IA Chat](https://github.com/NeoMambiOrg/ia-chat) has a complete example in
`iosApp/iosApp/CavsDeliveryBridge.swift` and `iosApp/Packages/OfflineAiCavs`.
On iOS the pull runs in the app's process (a background `URLSession` cannot run
it); if the app is suspended it continues where it stopped on the next launch.

## Requesting a model from the hub

```kotlin
orchestrator.enqueue(
    ModelDownloadRequest(
        id = "qwen2_5_1_5b",
        name = "Qwen2.5-1.5B-Instruct",
        fileName = "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm",
        url = card.directUrl,                       // HTTPS, resumable
        mirrors = listOf(card.sourceUrl),           // Hugging Face as last resort
        sizeBytes = card.sizeInBytes,
        sha256 = card.sha256,                       // from a source you trust
        cavs = CavsSource(
            hub = "https://models.neomambi.com",
            namespace = card.cavs.namespace,
            key = card.cavs.key,
            version = card.cavs.version,
        ),
    ),
)
```

`card` is an entry of the hub's catalogue (`GET /v1/catalog`, see
[MODEL_HUB_API.md](MODEL_HUB_API.md)). Take the SHA-256 from a source you trust
independently of the hub (IA Chat uses its own backend's catalogue), so a
compromised hub cannot hand over a different model.

## Failures and fallbacks

| CAVS result | What the downloader does |
|---|---|
| Network error | Keeps the partial work repository and retries later (Android: WorkManager backoff; iOS: after 15 s). After two attempts it switches to HTTPS. |
| Not found, integrity error, storage error, not enough space | Deletes the work repository and continues over HTTPS at once. |
| Cancelled | Keeps the work repository; a later download resumes it. |

Space: while a CAVS pull runs, the model needs room for the work repository and
for the file written out of it (about twice its size). The client checks this
first and reports `NO_SPACE`, so the downloader uses HTTPS, which needs only
the file's size. The work repository (`<model dir>/.cavs`) is deleted once the
file is in place.

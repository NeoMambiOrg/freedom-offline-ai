# Swift bridges for iOS

LiteRT-LM's iOS API is Swift-only and background `URLSession` downloads need
an app delegate hook, so the Kotlin side of the SDK talks to two small Swift
classes through interfaces it defines:

| Kotlin interface | Swift implementation | Used by |
|---|---|---|
| `NativeLlmBridge` | [`LiteRtLlmBridge.swift`](LiteRtLlmBridge.swift) | `IosInferenceEngine` |
| `NativeDownloadBridge` | [`BackgroundDownloadBridge.swift`](BackgroundDownloadBridge.swift) | `IosDownloadOrchestrator` |

## Setup

1. Copy both files into your iOS app target.
2. Add the Swift package `https://github.com/google-ai-edge/LiteRT-LM`
   (product `LiteRTLM`, tested with 0.18.1) to the app target.
3. Export the SDK from your Kotlin framework (`export(...)` in
   `binaries.framework { }` and `api(...)` for the dependency), then replace
   `import ComposeApp` in both files with your framework's module name.
4. Wire them at launch, before any Kotlin code uses the SDK:

```swift
class AppDelegate: NSObject, UIApplicationDelegate {
    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        BackgroundDownloadBridge.shared.activate()
        // Your Kotlin entry point creates IosInferenceEngine(llmBridge) and
        // IosDownloadOrchestrator(bridge = downloadBridge, …) with these:
        MyKotlinApp.shared.start(
            llmBridge: LiteRtLlmBridge(),
            downloadBridge: BackgroundDownloadBridge.shared
        )
        return true
    }

    // iOS relaunches the app in the background when a download finishes.
    func application(
        _ application: UIApplication,
        handleEventsForBackgroundURLSession identifier: String,
        completionHandler: @escaping () -> Void
    ) {
        if identifier == BackgroundDownloadBridge.sessionIdentifier {
            BackgroundDownloadBridge.shared.backgroundCompletionHandler = completionHandler
            BackgroundDownloadBridge.shared.activate()
        } else {
            completionHandler()
        }
    }
}
```

To localise the texts, set `BackgroundDownloadBridge.texts` and
`LiteRtLlmBridge.insufficientMemoryText` before `activate()`.

These files are part of the SDK and licensed under Apache-2.0;
`BackgroundDownloadBridge.swift` contains portions adapted from Google AI Edge
Gallery (see the header and [NOTICE](../NOTICE)).

## Optional: CAVS DB delivery

To pull models from a CAVS DB hub (see [`docs/MODEL_DELIVERY.md`](../docs/MODEL_DELIVERY.md)):

1. Download `OfflineAiCavs-swift.zip` from the
   [release](https://github.com/NeoMambiOrg/freedom-offline-ai/releases): it is a
   local Swift package (`Package.swift`, the generated Swift bindings and a
   reference to `OfflineAiCavsFFI.xcframework.zip` with its checksum). Unzip it
   into your project and add it as a local package; link the `OfflineAiCavs`
   product to the app target.
2. Copy [`CavsDeliveryBridge.swift`](CavsDeliveryBridge.swift) into the app
   target (replace `import ComposeApp` as above).
3. Install it at launch, before the first download:

```swift
CavsDeliveries.shared.install(delivery: CavsDeliveryBridge())
```

Without these steps the SDK downloads every model over HTTPS.

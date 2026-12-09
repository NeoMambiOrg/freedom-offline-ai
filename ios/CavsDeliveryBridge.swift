// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC

import Foundation
import ComposeApp
import OfflineAiCavs

/// Swift implementation of the Kotlin `CavsDelivery`: pulls models from the
/// CAVS DB model hub with the native client (`OfflineAiCavs` package). The SDK
/// calls `pull` from a background thread and falls back to HTTPS when it fails.
final class CavsDeliveryBridge: NSObject, CavsDelivery {

    func pull(request: CavsPullRequest, listener: CavsPullListener) -> CavsPullResult {
        let token = CancelToken()
        let progress = ProgressRelay(listener: listener, token: token)
        do {
            let outcome = try pullModel(
                request: PullRequest(
                    hubUrl: request.source.hub,
                    namespace: request.source.namespace_,
                    key: request.source.key,
                    version: request.source.version.map { UInt64(truncating: $0) },
                    workDir: request.workDir,
                    destFile: request.destFile,
                    expectedSha256: request.expectedSha256,
                    expectedSize: UInt64(max(request.expectedSize, 0))
                ),
                progress: progress,
                cancel: token
            )
            // Keep the model out of iCloud/iTunes backups, like the HTTPS path.
            var url = URL(fileURLWithPath: request.destFile)
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try? url.setResourceValues(values)
            return CavsPullResult(
                failure: nil,
                message: nil,
                sizeBytes: Int64(outcome.sizeBytes),
                sha256: outcome.sha256,
                bytesFetched: Int64(outcome.bytesFetched),
                chunksReused: Int64(outcome.chunksReused)
            )
        } catch let error as CavsError {
            return CavsPullResult(
                failure: Self.failure(of: error),
                message: "\(error)",
                sizeBytes: 0,
                sha256: nil,
                bytesFetched: 0,
                chunksReused: 0
            )
        } catch {
            return CavsPullResult(
                failure: .storage,
                message: error.localizedDescription,
                sizeBytes: 0,
                sha256: nil,
                bytesFetched: 0,
                chunksReused: 0
            )
        }
    }

    private static func failure(of error: CavsError) -> CavsFailure {
        switch error {
        case .Network: return .network
        case .NotFound: return .notFound
        case .Integrity: return .integrity
        case .Storage: return .storage
        case .InsufficientSpace: return .noSpace
        case .Cancelled: return .cancelled
        }
    }
}

/// Forwards native progress to the Kotlin listener and turns its
/// cancellation into the native cancel token.
private final class ProgressRelay: PullProgress {
    private let listener: CavsPullListener
    private let token: CancelToken

    init(listener: CavsPullListener, token: CancelToken) {
        self.listener = listener
        self.token = token
    }

    func onProgress(phase: PullPhase, done: UInt64, total: UInt64) {
        if listener.isCancelled() { token.cancel() }
        listener.onProgress(writing: phase == .writing, done: Int64(done), total: Int64(total))
    }
}

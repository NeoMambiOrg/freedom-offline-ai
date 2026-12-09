// SPDX-License-Identifier: Apache-2.0
// Copyright 2025-2026 Neo Mambi, LLC
//
// Portions of this file may be adapted from Google AI Edge Gallery
// (https://github.com/google-ai-edge/gallery), Copyright 2025-2026 Google LLC,
// licensed under the Apache License, Version 2.0. Modified by Neo Mambi, LLC:
// rewritten for Kotlin Multiplatform (Android and iOS). See NOTICE.

import Foundation
import UIKit
import UserNotifications
import ComposeApp // Replace with the name of the Kotlin framework that exports the SDK.

/// Swift implementation of the Kotlin `NativeDownloadBridge`.
///
/// Uses a background `URLSession`, so multi-gigabyte model downloads keep
/// going while the app is suspended and survive the app being terminated.
/// Each task carries `modelId` + Kotlin metadata in `taskDescription`, which
/// lets events that arrive in a later launch be routed back to the model.
/// Partial data is kept as resume data, so cancelling or losing the network
/// continues the transfer instead of restarting it.
final class BackgroundDownloadBridge: NSObject, NativeDownloadBridge, URLSessionDownloadDelegate {

    static let shared = BackgroundDownloadBridge()
    static let sessionIdentifier = "\(Bundle.main.bundleIdentifier ?? "app").model-downloads"

    /// Notification and error texts. Replace them (before `activate()`) to localise.
    struct Texts {
        var invalidUrl = "Invalid download URL"
        var downloadedTitle = "Model downloaded"
        var downloadedBody = "It is ready to use."
        var pausedTitle = "Download paused"
        var pausedBody = "The download will continue when the connection is back."
        var interruptedTitle = "Download interrupted"
        var interruptedBody = "Open the app and try again to continue."
        var retryToResume = "Try again to resume."
    }
    static var texts = Texts()

    /// Handed over by the AppDelegate when iOS relaunches the app for session events.
    var backgroundCompletionHandler: (() -> Void)?

    private let lock = NSLock()
    private var listener: NativeDownloadListener?
    private var lastProgressEmit: [String: TimeInterval] = [:]
    /// Automatic resumes after network errors, per model, since the user started it.
    private var networkResumes: [String: Int] = [:]

    private lazy var session: URLSession = {
        let config = URLSessionConfiguration.background(withIdentifier: Self.sessionIdentifier)
        config.isDiscretionary = false
        config.sessionSendsLaunchEvents = true
        config.allowsCellularAccess = true
        config.timeoutIntervalForResource = 60 * 60 * 24
        let queue = OperationQueue()
        queue.maxConcurrentOperationCount = 1
        return URLSession(configuration: config, delegate: self, delegateQueue: queue)
    }()

    private var resumeDir: URL {
        let dir = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("download_resume", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    private var stagingDir: URL {
        let dir = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("nmiac_models/.incoming", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    /// Touching the session reconnects to transfers started in a previous launch.
    func activate() {
        _ = session
    }

    // MARK: - NativeDownloadBridge

    func setListener(listener: NativeDownloadListener) {
        lock.lock()
        self.listener = listener
        lock.unlock()
    }

    func start(modelId: String, url: String, authToken: String, metadata: String) {
        // Asked when the user starts a download, the moment the "download
        // finished" notification becomes relevant. iOS only prompts once.
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _, _ in }
        lock.lock()
        networkResumes[modelId] = 0
        lock.unlock()
        session.getAllTasks { [self] tasks in
            // One transfer per model: a retry while it is still running keeps
            // the existing transfer instead of throwing its progress away.
            if let running = tasks.first(where: { Self.modelId(of: $0) == modelId && $0.state == .running }) {
                currentListener()?.onProgress(
                    modelId: modelId, metadata: metadata,
                    bytesDownloaded: running.countOfBytesReceived,
                    totalBytes: max(running.countOfBytesExpectedToReceive, 0)
                )
                return
            }
            tasks.filter { Self.modelId(of: $0) == modelId }.forEach { $0.cancel() }

            let task: URLSessionDownloadTask
            if let resumeData = try? Data(contentsOf: resumeFile(modelId)) {
                task = session.downloadTask(withResumeData: resumeData)
                try? FileManager.default.removeItem(at: resumeFile(modelId))
            } else {
                guard let remote = URL(string: url) else {
                    currentListener()?.onFinished(
                        modelId: modelId, metadata: metadata, filePath: nil, httpStatus: 0,
                        error: Self.texts.invalidUrl, cancelled: false
                    )
                    return
                }
                var request = URLRequest(url: remote)
                if !authToken.isEmpty {
                    request.setValue("Bearer \(authToken)", forHTTPHeaderField: "Authorization")
                }
                task = session.downloadTask(with: request)
            }
            task.taskDescription = Self.encode(modelId: modelId, metadata: metadata)
            task.resume()
            currentListener()?.onProgress(modelId: modelId, metadata: metadata, bytesDownloaded: 0, totalBytes: 0)
        }
    }

    func cancel(modelId: String) {
        session.getAllTasks { [self] tasks in
            for case let task as URLSessionDownloadTask in tasks where Self.modelId(of: task) == modelId {
                task.cancel { resumeData in
                    if let resumeData { try? resumeData.write(to: self.resumeFile(modelId)) }
                }
            }
        }
    }

    func reportActiveDownloads() {
        session.getAllTasks { [self] tasks in
            for task in tasks where task.state == .running || task.state == .suspended {
                guard let (modelId, metadata) = Self.decode(task.taskDescription) else { continue }
                currentListener()?.onProgress(
                    modelId: modelId, metadata: metadata,
                    bytesDownloaded: task.countOfBytesReceived,
                    totalBytes: max(task.countOfBytesExpectedToReceive, 0)
                )
            }
        }
    }

    // MARK: - URLSessionDownloadDelegate

    func urlSession(
        _ session: URLSession, downloadTask: URLSessionDownloadTask,
        didWriteData bytesWritten: Int64, totalBytesWritten: Int64, totalBytesExpectedToWrite: Int64
    ) {
        guard let (modelId, metadata) = Self.decode(downloadTask.taskDescription) else { return }
        // Throttle to ~5 updates per second, like the Android worker.
        let now = Date().timeIntervalSince1970
        lock.lock()
        let last = lastProgressEmit[modelId] ?? 0
        let emit = now - last >= 0.2
        if emit { lastProgressEmit[modelId] = now }
        lock.unlock()
        guard emit else { return }
        currentListener()?.onProgress(
            modelId: modelId, metadata: metadata,
            bytesDownloaded: totalBytesWritten, totalBytes: max(totalBytesExpectedToWrite, 0)
        )
    }

    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didFinishDownloadingTo location: URL) {
        guard let (modelId, metadata) = Self.decode(downloadTask.taskDescription) else { return }
        let status = (downloadTask.response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200...299).contains(status) || status == 0 else {
            currentListener()?.onFinished(
                modelId: modelId, metadata: metadata, filePath: nil, httpStatus: Int32(status),
                error: "HTTP \(status): \(HTTPURLResponse.localizedString(forStatusCode: status))", cancelled: false
            )
            return
        }
        // `location` is deleted as soon as this method returns, so move it now.
        let staged = stagingDir.appendingPathComponent("\(modelId).download")
        do {
            try? FileManager.default.removeItem(at: staged)
            try FileManager.default.moveItem(at: location, to: staged)
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            var stagedUrl = staged
            try? stagedUrl.setResourceValues(values)
            currentListener()?.onFinished(
                modelId: modelId, metadata: metadata, filePath: staged.path, httpStatus: Int32(status),
                error: nil, cancelled: false
            )
            notifyIfInBackground(title: Self.texts.downloadedTitle, body: Self.texts.downloadedBody)
        } catch {
            currentListener()?.onFinished(
                modelId: modelId, metadata: metadata, filePath: nil, httpStatus: Int32(status),
                error: "No se pudo guardar el archivo descargado: \(error.localizedDescription)", cancelled: false
            )
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard let error, let (modelId, metadata) = Self.decode(task.taskDescription) else { return }
        let nsError = error as NSError
        if let resumeData = nsError.userInfo[NSURLSessionDownloadTaskResumeData] as? Data {
            try? resumeData.write(to: resumeFile(modelId))
        }
        let cancelled = nsError.domain == NSURLErrorDomain && nsError.code == NSURLErrorCancelled
        let resumeData = nsError.userInfo[NSURLSessionDownloadTaskResumeData] as? Data

        // A dropped connection pauses the download instead of failing it: the
        // transfer restarts from its resume data, and a background session
        // waits for the network before going on (as AI Edge Gallery 1.0.23).
        lock.lock()
        let attempts = networkResumes[modelId] ?? 0
        lock.unlock()
        let outcome = DownloadOutcomes.shared.classify(
            cancelledByUser: cancelled,
            transientNetworkError: Self.isTransientNetworkError(nsError),
            partialBytes: task.countOfBytesReceived,
            resumeAttempts: Int32(attempts)
        )
        if outcome == .paused, let resumeData {
            lock.lock()
            networkResumes[modelId] = attempts + 1
            lock.unlock()
            try? FileManager.default.removeItem(at: resumeFile(modelId))
            let resumed = session.downloadTask(withResumeData: resumeData)
            resumed.taskDescription = task.taskDescription
            resumed.resume()
            currentListener()?.onPaused(
                modelId: modelId, metadata: metadata,
                bytesDownloaded: task.countOfBytesReceived,
                totalBytes: max(task.countOfBytesExpectedToReceive, 0)
            )
            notifyIfInBackground(
                title: Self.texts.pausedTitle,
                body: Self.texts.pausedBody
            )
            return
        }

        currentListener()?.onFinished(
            modelId: modelId, metadata: metadata, filePath: nil, httpStatus: 0,
            error: cancelled ? nil : "\(error.localizedDescription) \(Self.texts.retryToResume)",
            cancelled: cancelled
        )
        if !cancelled {
            notifyIfInBackground(title: Self.texts.interruptedTitle, body: Self.texts.interruptedBody)
        }
    }

    func urlSessionDidFinishEvents(forBackgroundURLSession session: URLSession) {
        DispatchQueue.main.async {
            self.backgroundCompletionHandler?()
            self.backgroundCompletionHandler = nil
        }
    }

    // MARK: - Helpers

    private func currentListener() -> NativeDownloadListener? {
        lock.lock(); defer { lock.unlock() }
        return listener
    }

    private func resumeFile(_ modelId: String) -> URL {
        let safe = modelId.replacingOccurrences(of: "/", with: "_")
        return resumeDir.appendingPathComponent("\(safe).resume")
    }

    private func notifyIfInBackground(title: String, body: String) {
        DispatchQueue.main.async {
            guard UIApplication.shared.applicationState != .active else { return }
            let content = UNMutableNotificationContent()
            content.title = title
            content.body = body
            UNUserNotificationCenter.current().add(
                UNNotificationRequest(identifier: UUID().uuidString, content: content, trigger: nil)
            )
        }
    }

    private static func isTransientNetworkError(_ error: NSError) -> Bool {
        guard error.domain == NSURLErrorDomain else { return false }
        switch error.code {
        case NSURLErrorNetworkConnectionLost, NSURLErrorNotConnectedToInternet, NSURLErrorTimedOut,
             NSURLErrorCannotConnectToHost, NSURLErrorCannotFindHost, NSURLErrorDNSLookupFailed,
             NSURLErrorDataNotAllowed, NSURLErrorInternationalRoamingOff, NSURLErrorCallIsActive,
             NSURLErrorBackgroundSessionWasDisconnected, NSURLErrorSecureConnectionFailed:
            return true
        default:
            return false
        }
    }

    private static func encode(modelId: String, metadata: String) -> String {
        let payload = ["modelId": modelId, "metadata": metadata]
        let data = (try? JSONSerialization.data(withJSONObject: payload)) ?? Data()
        return String(data: data, encoding: .utf8) ?? ""
    }

    private static func decode(_ description: String?) -> (String, String)? {
        guard let data = description?.data(using: .utf8),
              let payload = try? JSONSerialization.jsonObject(with: data) as? [String: String],
              let modelId = payload["modelId"], let metadata = payload["metadata"] else { return nil }
        return (modelId, metadata)
    }

    private static func modelId(of task: URLSessionTask) -> String? {
        decode(task.taskDescription)?.0
    }
}

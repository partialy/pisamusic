import Foundation

nonisolated enum DownloadTransferError: LocalizedError, Sendable {
    case retryableLink
    case httpStatus(Int)
    case invalidResponse
    case ioFailed

    var errorDescription: String? {
        switch self {
        case .retryableLink: "下载链接已失效，请重试"
        case .httpStatus(let code): "下载服务器返回异常（HTTP \(code)）"
        case .invalidResponse: "下载响应无效，请重试"
        case .ioFailed: "本地写入失败，请检查可用存储空间"
        }
    }

    static func localizedMessage(for error: Error) -> String {
        if let transfer = error as? DownloadTransferError, let message = transfer.errorDescription {
            return message
        }
        if let urlError = error as? URLError {
            switch urlError.code {
            case .notConnectedToInternet, .networkConnectionLost:
                return "网络连接已断开，请检查网络后重试"
            case .timedOut:
                return "下载连接超时，请重试"
            case .cannotFindHost, .cannotConnectToHost:
                return "无法连接下载服务器，请重试"
            default:
                return "网络传输失败，请重试"
            }
        }
        if let download = error as? SongDownloadError, let message = download.errorDescription {
            return message
        }
        return error.localizedDescription
    }
}

nonisolated struct DownloadTransferMetadata: Sendable {
    let downloadedBytes: Int64
    let totalBytes: Int64
    let etag: String?
    let lastModified: String?
}

nonisolated struct DownloadTransferProgress: Sendable {
    let downloadedBytes: Int64
    let totalBytes: Int64
    let progress: Double
    let etag: String?
    let lastModified: String?
}

/// 后台块级流式下载传输器：
/// - 通过 `URLSessionDataDelegate` 在独立串行队列直接写 `FileHandle`，完全脱离 `@MainActor`；
/// - 支持 `Range` / `If-Range` 断点续传（206 追加、200 重写、416 清理重下、401/403/404 抛 `.retryableLink`）；
/// - 进度回调先在后台按 ≥200ms 或 ≥1% 节流，再交由调用方更新 UI 与数据库。
nonisolated enum DownloadStreamTransfer {
    static func download(
        url: URL,
        to stagingURL: URL,
        etag: String?,
        lastModified: String?,
        onProgress: @escaping @Sendable (DownloadTransferProgress) -> Void
    ) async throws -> DownloadTransferMetadata {
        try FileManager.default.createDirectory(
            at: stagingURL.deletingLastPathComponent(),
            withIntermediateDirectories: true
        )
        var existingBytes: Int64 = 0
        if FileManager.default.fileExists(atPath: stagingURL.path),
           let attrs = try? FileManager.default.attributesOfItem(atPath: stagingURL.path),
           let size = attrs[.size] as? NSNumber {
            existingBytes = size.int64Value
        }

        var request = URLRequest(url: url)
        request.timeoutInterval = 45
        if existingBytes > 0 {
            request.setValue("bytes=\(existingBytes)-", forHTTPHeaderField: "Range")
            if let etag, !etag.isEmpty {
                request.setValue(etag, forHTTPHeaderField: "If-Range")
            } else if let lastModified, !lastModified.isEmpty {
                request.setValue(lastModified, forHTTPHeaderField: "If-Range")
            }
        }

        let box = SessionBox()
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                let delegate = Delegate(
                    stagingURL: stagingURL,
                    existingBytes: existingBytes,
                    onProgress: onProgress,
                    continuation: continuation
                )
                let queue = OperationQueue()
                queue.name = "cn.partialy.PisaMusic.download-transfer"
                queue.maxConcurrentOperationCount = 1
                queue.qualityOfService = .utility

                let config = URLSessionConfiguration.ephemeral
                config.timeoutIntervalForRequest = 45
                config.timeoutIntervalForResource = 0
                let session = URLSession(configuration: config, delegate: delegate, delegateQueue: queue)
                delegate.attach(session: session)
                box.set(session)
                let task = session.dataTask(with: request)
                task.resume()
            }
        } onCancel: {
            box.cancel()
        }
    }

    private nonisolated final class SessionBox: @unchecked Sendable {
        private let lock = NSLock()
        private var session: URLSession?
        private var cancelled = false

        func set(_ session: URLSession) {
            lock.lock()
            let shouldCancel = cancelled
            self.session = session
            lock.unlock()
            if shouldCancel { session.invalidateAndCancel() }
        }

        func cancel() {
            lock.lock()
            cancelled = true
            let current = session
            lock.unlock()
            current?.invalidateAndCancel()
        }
    }

    private nonisolated final class Delegate: NSObject, URLSessionDataDelegate, @unchecked Sendable {
        private let stagingURL: URL
        private var existingBytes: Int64
        private let onProgress: @Sendable (DownloadTransferProgress) -> Void
        private var continuation: CheckedContinuation<DownloadTransferMetadata, Error>?
        private weak var session: URLSession?

        private var fileHandle: FileHandle?
        private var downloadedBytes: Int64 = 0
        private var totalBytes: Int64 = 0
        private var etag: String?
        private var lastModified: String?
        private var lastReportedTime: CFAbsoluteTime = 0
        private var lastReportedProgress: Double = -1
        private var terminalError: Error?

        init(
            stagingURL: URL,
            existingBytes: Int64,
            onProgress: @escaping @Sendable (DownloadTransferProgress) -> Void,
            continuation: CheckedContinuation<DownloadTransferMetadata, Error>
        ) {
            self.stagingURL = stagingURL
            self.existingBytes = existingBytes
            self.onProgress = onProgress
            self.continuation = continuation
        }

        func attach(session: URLSession) {
            self.session = session
        }

        func urlSession(
            _ session: URLSession,
            dataTask: URLSessionDataTask,
            didReceive response: URLResponse,
            completionHandler: @escaping (URLSession.ResponseDisposition) -> Void
        ) {
            guard let http = response as? HTTPURLResponse else {
                fail(DownloadTransferError.invalidResponse, dataTask: dataTask)
                completionHandler(.cancel)
                return
            }
            let fm = FileManager.default
            if [401, 403, 404].contains(http.statusCode) {
                fail(DownloadTransferError.retryableLink, dataTask: dataTask)
                completionHandler(.cancel)
                return
            }
            if http.statusCode == 416 {
                try? fm.removeItem(at: stagingURL)
                fail(DownloadTransferError.retryableLink, dataTask: dataTask)
                completionHandler(.cancel)
                return
            }
            guard (200...299).contains(http.statusCode) else {
                fail(DownloadTransferError.httpStatus(http.statusCode), dataTask: dataTask)
                completionHandler(.cancel)
                return
            }

            let isResume = http.statusCode == 206 && existingBytes > 0
            if !isResume {
                existingBytes = 0
                if fm.fileExists(atPath: stagingURL.path) {
                    try? fm.removeItem(at: stagingURL)
                }
                fm.createFile(atPath: stagingURL.path, contents: nil)
            }

            do {
                let handle = try FileHandle(forWritingTo: stagingURL)
                if isResume { try handle.seekToEnd() }
                fileHandle = handle
            } catch {
                fail(DownloadTransferError.ioFailed, dataTask: dataTask)
                completionHandler(.cancel)
                return
            }

            let contentLength = http.expectedContentLength > 0 ? http.expectedContentLength : 0
            totalBytes = isResume
                ? (Self.parseContentRangeTotal(http.value(forHTTPHeaderField: "Content-Range")) ?? (existingBytes + contentLength))
                : contentLength
            downloadedBytes = existingBytes
            etag = http.value(forHTTPHeaderField: "ETag")
            lastModified = http.value(forHTTPHeaderField: "Last-Modified")
            reportProgress(force: true)
            completionHandler(.allow)
        }

        func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
            guard terminalError == nil, let fileHandle else { return }
            do {
                try fileHandle.write(contentsOf: data)
                downloadedBytes += Int64(data.count)
                reportProgress(force: false)
            } catch {
                fail(DownloadTransferError.ioFailed, dataTask: dataTask)
                dataTask.cancel()
            }
        }

        func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
            try? fileHandle?.close()
            fileHandle = nil

            let result: Result<DownloadTransferMetadata, Error>
            if let terminalError {
                result = .failure(terminalError)
            } else if let error {
                let nsError = error as NSError
                if nsError.domain == NSURLErrorDomain && nsError.code == NSURLErrorCancelled {
                    result = .failure(CancellationError())
                } else {
                    result = .failure(error)
                }
            } else {
                reportProgress(force: true)
                result = .success(DownloadTransferMetadata(
                    downloadedBytes: downloadedBytes,
                    totalBytes: totalBytes,
                    etag: etag,
                    lastModified: lastModified
                ))
            }

            let cont = continuation
            continuation = nil
            session.finishTasksAndInvalidate()
            cont?.resume(with: result)
        }

        private func fail(_ error: Error, dataTask: URLSessionDataTask) {
            if terminalError == nil { terminalError = error }
            try? fileHandle?.close()
            fileHandle = nil
            dataTask.cancel()
        }

        private func reportProgress(force: Bool) {
            let now = CFAbsoluteTimeGetCurrent()
            let progress = totalBytes > 0 ? min(0.99, Double(downloadedBytes) / Double(totalBytes)) : 0
            guard force || (now - lastReportedTime) >= 0.2 || abs(progress - lastReportedProgress) >= 0.01 else { return }
            lastReportedTime = now
            lastReportedProgress = progress
            onProgress(DownloadTransferProgress(
                downloadedBytes: downloadedBytes,
                totalBytes: totalBytes,
                progress: progress,
                etag: etag,
                lastModified: lastModified
            ))
        }

        private static func parseContentRangeTotal(_ header: String?) -> Int64? {
            guard let header, let slash = header.lastIndex(of: "/") else { return nil }
            let suffix = header[header.index(after: slash)...].trimmingCharacters(in: .whitespaces)
            return Int64(suffix)
        }
    }
}

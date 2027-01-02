import Foundation
import Darwin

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
        expectedTotal: Int64? = nil,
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
        request.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
        let strongETag = strongValidator(etag)
        let validator = strongETag ?? lastModified.flatMap { $0.isEmpty ? nil : $0 }
        let validatorHeader = strongETag == nil ? "Last-Modified" : "ETag"
        if existingBytes > 0, let validator, let handle = try? FileHandle(forReadingFrom: stagingURL),
           matchesCheckpoint(handle, header: validatorHeader, value: validator) {
            request.setValue("bytes=\(existingBytes)-", forHTTPHeaderField: "Range")
            request.setValue(validator, forHTTPHeaderField: "If-Range")
        }

        let box = SessionBox()
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                let delegate = Delegate(
                    stagingURL: stagingURL,
                    existingBytes: request.value(forHTTPHeaderField: "Range") == nil ? 0 : existingBytes,
                    expectedTotal: expectedTotal,
                    validatorHeader: validatorHeader,
                    validator: validator,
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
                let task = session.dataTask(with: request)
                box.start(task)
            }
        } onCancel: {
            box.cancel()
        }
    }

    private static let checkpoint = "cn.partialy.PisaMusic.download-validator"

    private static func strongValidator(_ value: String?) -> String? {
        value.flatMap { $0.count >= 2 && $0.hasPrefix("\"") && $0.hasSuffix("\"") ? $0 : nil }
    }

    private static func matchesCheckpoint(_ handle: FileHandle, header: String, value: String) -> Bool {
        let expected = Array("\(header)\n\(value)".utf8)
        guard expected.count <= 4096 else { return false }
        var stored = [UInt8](repeating: 0, count: expected.count)
        let count = stored.withUnsafeMutableBytes {
            fgetxattr(handle.fileDescriptor, checkpoint, $0.baseAddress, $0.count, 0, 0)
        }
        return count == expected.count && stored == expected
    }

    private static func setCheckpoint(_ handle: FileHandle, etag: String?, lastModified: String?) {
        // 在写入正文前把校验标记与 .part 绑定，避免界面进度未落库时沿用旧资源校验值。
        fremovexattr(handle.fileDescriptor, checkpoint, 0)
        let header = strongValidator(etag).map { "ETag\n\($0)" } ?? lastModified.map { "Last-Modified\n\($0)" }
        guard let header else { return }
        let data = Data(header.utf8)
        guard data.count <= 4096 else { return }
        data.withUnsafeBytes { _ = fsetxattr(handle.fileDescriptor, checkpoint, $0.baseAddress, $0.count, 0, 0) }
    }

    private nonisolated final class SessionBox: @unchecked Sendable {
        private let lock = NSLock()
        private var task: URLSessionDataTask?
        private var cancelled = false

        func start(_ task: URLSessionDataTask) {
            lock.lock()
            self.task = task
            if cancelled { task.cancel() }
            else { task.resume() }
            lock.unlock()
        }

        func cancel() {
            lock.lock()
            cancelled = true
            let current = task
            lock.unlock()
            current?.cancel()
        }
    }

    private nonisolated final class Delegate: NSObject, URLSessionDataDelegate, @unchecked Sendable {
        private let stagingURL: URL
        private let existingBytes: Int64
        private let expectedTotal: Int64?
        private let validatorHeader: String
        private let validator: String?
        private let onProgress: @Sendable (DownloadTransferProgress) -> Void
        private var continuation: CheckedContinuation<DownloadTransferMetadata, Error>?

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
            expectedTotal: Int64?,
            validatorHeader: String,
            validator: String?,
            onProgress: @escaping @Sendable (DownloadTransferProgress) -> Void,
            continuation: CheckedContinuation<DownloadTransferMetadata, Error>
        ) {
            self.stagingURL = stagingURL
            self.existingBytes = existingBytes
            self.expectedTotal = expectedTotal
            self.validatorHeader = validatorHeader
            self.validator = validator
            self.onProgress = onProgress
            self.continuation = continuation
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
                fail(DownloadTransferError.retryableLink, dataTask: dataTask)
                completionHandler(.cancel)
                return
            }
            guard http.statusCode == 200 || http.statusCode == 206 else {
                fail(DownloadTransferError.httpStatus(http.statusCode), dataTask: dataTask)
                completionHandler(.cancel)
                return
            }

            let isResume = http.statusCode == 206
            let contentLength = max(0, http.expectedContentLength)
            if let encoding = http.value(forHTTPHeaderField: "Content-Encoding"), encoding.lowercased() != "identity" {
                fail(DownloadTransferError.invalidResponse, dataTask: dataTask)
                completionHandler(.cancel)
                return
            }
            if isResume {
                guard existingBytes > 0, let validator,
                      http.value(forHTTPHeaderField: validatorHeader) == validator,
                      let range = HTTPContentRange(http.value(forHTTPHeaderField: "Content-Range")),
                      range.start == existingBytes, range.end == range.total - 1,
                      expectedTotal.map({ $0 == range.total }) ?? true,
                      contentLength == 0 || contentLength == range.length else {
                    fail(DownloadTransferError.retryableLink, dataTask: dataTask)
                    completionHandler(.cancel)
                    return
                }
                totalBytes = range.total
            } else {
                totalBytes = contentLength
                if !fm.fileExists(atPath: stagingURL.path) { fm.createFile(atPath: stagingURL.path, contents: nil) }
            }

            do {
                let handle = try FileHandle(forWritingTo: stagingURL)
                fileHandle = handle
                if isResume {
                    guard try handle.seekToEnd() == UInt64(existingBytes) else { throw DownloadTransferError.ioFailed }
                } else {
                    try handle.truncate(atOffset: 0)
                }
            } catch {
                fail(DownloadTransferError.ioFailed, dataTask: dataTask)
                completionHandler(.cancel)
                return
            }

            downloadedBytes = isResume ? existingBytes : 0
            etag = http.value(forHTTPHeaderField: "ETag")
            lastModified = http.value(forHTTPHeaderField: "Last-Modified")
            if let fileHandle { setCheckpoint(fileHandle, etag: etag, lastModified: lastModified) }
            reportProgress(force: true)
            completionHandler(.allow)
        }

        func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
            guard terminalError == nil, let fileHandle else { return }
            guard totalBytes == 0 || Int64(data.count) <= totalBytes - downloadedBytes else {
                fail(DownloadTransferError.retryableLink, dataTask: dataTask)
                return
            }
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
            } else if downloadedBytes == 0 || (totalBytes > 0 && downloadedBytes != totalBytes) {
                result = .failure(URLError(.networkConnectionLost))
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
    }
}

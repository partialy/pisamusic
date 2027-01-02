import Foundation

/// 私有图片与公开封面共用无 Cookie 的限长分块接收，缓存策略由调用方决定。
nonisolated final class ImageDataLoader: NSObject, URLSessionDataDelegate, @unchecked Sendable {
    static let shared = ImageDataLoader()

    private struct Transfer {
        let maxBytes: Int
        let continuation: CheckedContinuation<(Data, HTTPURLResponse), Error>
        var response: HTTPURLResponse?
        var data = Data()
        var failure: APIError?
    }

    private let lock = NSLock()
    private var transfers: [Int: Transfer] = [:]
    private var session: URLSession!

    private override init() {
        super.init()
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpShouldSetCookies = false
        configuration.httpCookieStorage = nil
        configuration.urlCredentialStorage = nil
        configuration.urlCache = nil
        configuration.timeoutIntervalForRequest = 15
        configuration.timeoutIntervalForResource = 30
        let queue = OperationQueue()
        queue.name = "cn.partialy.PisaMusic.image-data"
        queue.maxConcurrentOperationCount = 1
        queue.qualityOfService = .utility
        session = URLSession(configuration: configuration, delegate: self, delegateQueue: queue)
    }

    func load(_ url: URL, maxBytes: Int) async throws -> (Data, HTTPURLResponse) {
        try Task.checkCancellation()
        guard Self.permits(url), maxBytes > 0 else { throw APIError.imageInvalid }
        var request = URLRequest(url: url)
        request.setValue("Mozilla/5.0 (iPhone; CPU iPhone OS 26_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148", forHTTPHeaderField: "User-Agent")
        request.setValue("image/avif,image/webp,image/*,*/*;q=0.8", forHTTPHeaderField: "Accept")
        if let referer = ArtworkReference.referer(for: url) {
            request.setValue(referer, forHTTPHeaderField: "Referer")
        }
        let handle = URLSessionTaskHandle()
        let result: (Data, HTTPURLResponse) = try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                let task = session.dataTask(with: request)
                lock.withLock {
                    transfers[task.taskIdentifier] = Transfer(maxBytes: maxBytes, continuation: continuation)
                }
                handle.start(task)
            }
        } onCancel: { handle.cancel() }
        try Task.checkCancellation()
        return result
    }

    private static func permits(_ url: URL) -> Bool {
        guard let scheme = url.scheme?.lowercased() else { return false }
        return (scheme == "https" || scheme == "http") && url.host != nil && url.user == nil && url.password == nil
    }

    func urlSession(_ session: URLSession, task: URLSessionTask,
                    willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest,
                    completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(request.url.map(Self.permits) == true ? request : nil)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse,
                    completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        let allow = lock.withLock {
            let id = dataTask.taskIdentifier
            guard let limit = transfers[id]?.maxBytes else { return false }
            guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode),
                  http.expectedContentLength <= Int64(limit) else {
                transfers[id]?.failure = .imageInvalid
                return false
            }
            transfers[id]?.response = http
            return true
        }
        completionHandler(allow ? .allow : .cancel)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        let allow = lock.withLock {
            let id = dataTask.taskIdentifier
            guard let limit = transfers[id]?.maxBytes,
                  let count = transfers[id]?.data.count, transfers[id]?.failure == nil else { return false }
            guard data.count <= limit - count else {
                transfers[id]?.failure = .imageInvalid
                return false
            }
            transfers[id]?.data.append(data)
            return true
        }
        if !allow { dataTask.cancel() }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard let transfer = lock.withLock({ transfers.removeValue(forKey: task.taskIdentifier) }) else { return }
        if let failure = transfer.failure { transfer.continuation.resume(throwing: failure) }
        else if let error {
            if (error as? URLError)?.code == .cancelled { transfer.continuation.resume(throwing: CancellationError()) }
            else { transfer.continuation.resume(throwing: APIError.network) }
        } else if let response = transfer.response, !transfer.data.isEmpty {
            transfer.continuation.resume(returning: (transfer.data, response))
        } else {
            transfer.continuation.resume(throwing: APIError.imageInvalid)
        }
    }
}

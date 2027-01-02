import Foundation

/// 连接结构化任务取消与 URLSession 的回调式传输。
nonisolated final class URLSessionTaskHandle: @unchecked Sendable {
    private let lock = NSLock()
    private var task: URLSessionTask?
    private var cancelled = false

    func start(_ task: URLSessionTask) {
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

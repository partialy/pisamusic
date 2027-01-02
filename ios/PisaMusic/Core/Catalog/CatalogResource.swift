import Foundation
import Observation

/// 跨首页、搜索和详情的加载状态。刷新可作废旧分页，同一页只允许一个请求。
@Observable
final class CatalogResource<Value> {
    private enum Operation { case load, next }
    private var contents: Value?
    private var expiresAt: Date?
    private(set) var isLoading = false
    private(set) var failed = false
    @ObservationIgnored private var pending: Task<Void, Never>?
    @ObservationIgnored private var pendingExpiration: Date?
    @ObservationIgnored private var pendingOperation: Operation?
    @ObservationIgnored private var requestID = UUID()

    var value: Value? {
        if let expiresAt, Date() >= expiresAt { return nil }
        return contents
    }

    func invalidate() {
        requestID = UUID()
        pending?.cancel(); pending = nil; pendingOperation = nil
        contents = nil; expiresAt = nil
        isLoading = false; failed = false
    }

    func load(force: Bool = false, expiresAt: Date? = nil, operation: @escaping () async throws -> Value) async {
        if let pending, pendingExpiration == expiresAt, !force || pendingOperation == .load {
            await pending.value
            return
        }
        guard force || value == nil else { return }
        await submit(.load, expiresAt: expiresAt, operation: operation)
    }

    private func submit(_ kind: Operation, expiresAt: Date?, operation: @escaping () async throws -> Value) async {
        pending?.cancel()
        let id = UUID()
        requestID = id; pendingExpiration = expiresAt; pendingOperation = kind
        isLoading = true; failed = false
        let task = Task { [weak self] in
            defer {
                if let self, requestID == id { pending = nil; pendingOperation = nil; isLoading = false }
            }
            do {
                let result = try await operation()
                guard let self, requestID == id, !Task.isCancelled, expiresAt.map({ Date() < $0 }) ?? true else { return }
                contents = result; self.expiresAt = expiresAt
            } catch is CancellationError {
                // 身份或路由变化作废的请求不产生可见错误。
            } catch {
                if let self, requestID == id, !Task.isCancelled { failed = true }
            }
        }
        pending = task
        await task.value
    }
    func loadNext(cursor: (Value) -> Int?, fetch: @escaping (Int) async throws -> Value,
                  merge: @escaping (Value, Value) -> Value) async {
        if let pending { await pending.value; return }
        guard let value, let offset = cursor(value) else { return }
        await submit(.next, expiresAt: expiresAt) { merge(value, try await fetch(offset)) }
    }
}

struct CatalogTrackPage {
    let tracks: [TrackSummary]
    let total: Int?
    let nextOffset: Int?

    func appending(_ next: Self) -> Self {
        var seen = Set(tracks.map(\.id))
        let added = next.tracks.filter { seen.insert($0.id).inserted }
        let advances = if let previous = nextOffset, let following = next.nextOffset { following > previous } else { false }
        return .init(tracks: tracks + added, total: next.total ?? total, nextOffset: added.isEmpty || !advances ? nil : next.nextOffset)
    }
}

extension CatalogResource where Value == CatalogTrackPage {
    func loadNext(_ operation: @escaping (Int) async throws -> CatalogTrackPage) async {
        await loadNext(cursor: \.nextOffset, fetch: operation, merge: { $0.appending($1) })
    }
}

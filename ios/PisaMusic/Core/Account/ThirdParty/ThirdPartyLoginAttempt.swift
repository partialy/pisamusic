import Foundation
import Observation
import Synchronization

/// 取消标记可在凭据写入的后台执行器中同步检查。
nonisolated final class ThirdPartyWorkToken: Sendable {
    let id = UUID()
    private let cancelled = Mutex(false)

    var isCancelled: Bool { cancelled.withLock { $0 } }
    func cancel() { cancelled.withLock { $0 = true } }

    func check() throws {
        try Task.checkCancellation()
        if isCancelled { throw CancellationError() }
    }
}

/// 每次登录独立拥有代理 Cookie、短信计数及当前请求；多个窗口不能复用或重置彼此的登录流程。
@Observable
final class ThirdPartyLoginAttempt {
    let provider: ThirdPartyProvider
    let accountID: String?
    let identityGeneration: Int
    let token = ThirdPartyWorkToken()
    let proxy: ThirdPartyProxyAuthClient?
    private(set) var isActive = true
    @ObservationIgnored private var task: Task<Void, Never>?

    init(provider: ThirdPartyProvider, accountID: String?, identityGeneration: Int, gateway: MusicGatewayClient?) {
        self.provider = provider
        self.accountID = accountID
        self.identityGeneration = identityGeneration
        if let gateway { proxy = ThirdPartyProxyAuthClient(gateway: gateway) }
        else { proxy = nil }
    }

    func run(_ action: @escaping @MainActor (ThirdPartyLoginAttempt) async -> Void) {
        guard isActive, task == nil else { return }
        task = Task { [weak self] in
            guard let self else { return }
            defer { task = nil }
            await action(self)
        }
    }

    func check() throws { try token.check() }

    func cancel() {
        isActive = false
        token.cancel()
        task?.cancel()
    }
}

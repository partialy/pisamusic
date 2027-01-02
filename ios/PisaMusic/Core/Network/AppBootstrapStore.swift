import Foundation
import Observation

/// 窗口/应用级启动配置状态仓库，记录服务端 `/api/config/v2/bootstrap` 返回的完整配置。
@Observable
final class AppBootstrapStore {
    private(set) var configuration: GatewayBootstrap?
    private(set) var loadedAt: Date?
    private(set) var isLoading = false
    private(set) var lastError: Error?

    var isReady: Bool { configuration != nil }
    var routeMode: MusicApiRouteMode { configuration?.apiRouteMode ?? .proxy }
    var routeRevision: Int64 { configuration?.apiRouteRevision ?? 0 }

    var catalogRoutingKey: CatalogRoutingKey? { configuration?.catalogRoutingKey }

    @ObservationIgnored private let gateway: MusicGatewayClient
    @ObservationIgnored private var pending: Task<Void, Never>?

    init(gateway: MusicGatewayClient) {
        self.gateway = gateway
        if let existing = gateway.currentConfiguration {
            configuration = existing
            loadedAt = .now
        }
        gateway.onConfigurationUpdated = { [weak self] config in
            guard let self else { return }
            self.configuration = config
            self.loadedAt = .now
            self.lastError = nil
        }
    }

    func refreshIfStale() async {
        if let loadedAt, Date().timeIntervalSince(loadedAt) < 300 { return }
        await load(force: isReady)
    }

    func load(force: Bool = false) async {
        if let pending { await pending.value; return }
        isLoading = true
        let task = Task { [weak self] in
            guard let self else { return }
            defer { self.isLoading = false; self.pending = nil }
            do {
                let config = try await self.gateway.configuration(refresh: force)
                if self.configuration == nil { self.configuration = config; self.loadedAt = .now }
                self.lastError = nil
            } catch is CancellationError {} catch { self.lastError = error }
        }
        pending = task
        await task.value
    }
}

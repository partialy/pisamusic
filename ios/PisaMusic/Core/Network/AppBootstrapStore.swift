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
    var routeMode: MusicApiRouteMode { configuration?.apiRouteMode ?? .direct }
    var routeRevision: Int64 { configuration?.apiRouteRevision ?? 0 }

    @ObservationIgnored private let gateway: MusicGatewayClient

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

    func load(force: Bool = false) async {
        isLoading = true
        defer { isLoading = false }
        do {
            let config = try await gateway.configuration(refresh: force)
            configuration = config
            loadedAt = .now
            lastError = nil
        } catch is CancellationError {
            return
        } catch {
            lastError = error
        }
    }
}

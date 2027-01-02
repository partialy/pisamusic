import Foundation
import Observation
import OSLog

/// 窗口/应用级启动配置状态仓库，记录服务端聚合启动接口返回的完整配置。
@Observable
final class AppBootstrapStore {
    private(set) var configuration: GatewayBootstrap?
    private(set) var loadedAt: Date?
    private(set) var isLoading = false
    private(set) var lastError: Error?
    private(set) var startupSnapshot: StartupPresentationData?
    private(set) var pendingAgreement: StartupAgreement?
    @ObservationIgnored private var observedIdentity: Int?
    @ObservationIgnored private var snapshotIdentity: Int?
    @ObservationIgnored private var presentedAnnouncements: Set<String> = []
    @ObservationIgnored private weak var account: AccountSessionStore?
    @ObservationIgnored private let device: DeviceIdentityService
    @ObservationIgnored private let environment: APIEnvironment

    var isReady: Bool { configuration != nil }
    var routeMode: MusicApiRouteMode { configuration?.apiRouteMode ?? .proxy }
    var routeRevision: Int64 { configuration?.apiRouteRevision ?? 0 }

    var catalogRoutingKey: CatalogRoutingKey? { configuration?.catalogRoutingKey }

    @ObservationIgnored private let logger = Logger(subsystem: "cn.partialy.PisaMusic", category: "startup")
    @ObservationIgnored private let gateway: MusicGatewayClient
    @ObservationIgnored private var pending: Task<Void, Never>?

    init(gateway: MusicGatewayClient, device: DeviceIdentityService, environment: APIEnvironment) {
        self.gateway = gateway
        self.device = device
        self.environment = environment
        gateway.startupLoader = { [weak self] in
            guard let self else { throw CancellationError() }
            return try await self.fetch()
        }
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

    func bind(_ account: AccountSessionStore) {
        self.account = account
        if observedIdentity == nil { observedIdentity = account.identityGeneration }
    }

    /// 登录或退出后，权限与私有摘要必须随身份更新。
    func refreshForIdentity() async {
        guard let expected = account?.identityGeneration, expected != observedIdentity else { return }
        observedIdentity = expected
        if snapshotIdentity == expected { return }
        configuration = nil
        startupSnapshot = nil
        gateway.clearSnapshot()
        if let pending { await pending.value }
        guard account?.identityGeneration == expected, snapshotIdentity != expected else { return }
        await load(force: true)
        // 首页可能先发起了旧身份的配置请求，等待其结束后再请求一次。
        if account?.identityGeneration == expected, snapshotIdentity != expected, lastError == nil {
            await load(force: true)
        }
    }

    private func fetch() async throws -> GatewayBootstrap {
        let token = account?.userCredentials?.userToken
        let identity = account?.identityGeneration
        let version = PreferenceStore.shared.value(PreferenceKeys.agreement(environment))
        func verifyIdentity() throws {
            guard account?.identityGeneration == identity, account?.userCredentials?.userToken == token else {
                throw CancellationError()
            }
        }
        let result: StartupSnapshot
        do {
            result = try await device.startup(agreementVersion: version, userToken: token)
        } catch let error as APIError where error.blocksStartup {
            configuration = nil
            startupSnapshot = nil
            gateway.clearSnapshot()
            lastError = error
            throw error
        }
        try verifyIdentity()
        if gateway.currentConfiguration?.clientRequestCache != result.bootstrap.clientRequestCache {
            await MediaCacheStore.shared.invalidateWrites(.lyrics)
            try verifyIdentity()
        }
        try account?.applyStartup(result.account, expectedToken: token)
        snapshotIdentity = account?.identityGeneration
        let accepted = PreferenceStore.shared.value(PreferenceKeys.agreement(environment))
        pendingAgreement = result.agreement.acceptedUpToDate || accepted == result.agreement.version ? nil : result.agreement
        startupSnapshot = result.presentation
        logger.info("启动配置已更新")
        return result.bootstrap
    }

    func acceptAgreement() {
        guard let agreement = pendingAgreement else { return }
        PreferenceStore.shared.set(agreement.version, for: PreferenceKeys.agreement(environment))
        pendingAgreement = nil
    }

    func claimStartupAnnouncement() -> StartupAnnouncement? {
        // 服务端排序决定首页优先项，关闭后不轮播剩余历史公告。
        guard isReady, pendingAgreement == nil,
              let item = startupSnapshot?.announcements.lazy.compactMap(StartupAnnouncement.init).first,
              !PreferenceStore.shared.value(PreferenceKeys.readAnnouncements(environment)).contains(item.id),
              presentedAnnouncements.insert(item.id).inserted else { return nil }
        return item
    }

    func markAnnouncementRead(_ id: String) {
        let key = PreferenceKeys.readAnnouncements(environment)
        var values = PreferenceStore.shared.value(key)
        values.removeAll { $0 == id }
        values.insert(id, at: 0)
        PreferenceStore.shared.set(Array(values.prefix(512)), for: key)
    }

    func refreshIfStale() async {
        if isReady, let loadedAt, Date().timeIntervalSince(loadedAt) < 300 { return }
        await load(force: isReady)
    }

    func load(force: Bool = false) async {
        if let pending { await pending.value; return }
        isLoading = true
        lastError = nil
        let task = Task { [weak self] in
            guard let self else { return }
            defer { self.isLoading = false; self.pending = nil }
            do {
                let config = try await self.loadConfiguration(refresh: force)
                if self.configuration == nil { self.configuration = config; self.loadedAt = .now }
                self.lastError = nil
            } catch is CancellationError {
                if !self.isReady {
                    self.lastError = StartupInterruptedError()
                    self.logger.info("启动请求中断，等待重新加载")
                }
            } catch {
                self.lastError = error
                if let api = error as? APIError {
                    switch api {
                    case .server(let status, let code, _, _, _):
                        self.logger.warning("启动接口失败，HTTP \(status, privacy: .public)，业务码 \(code, privacy: .public)")
                    case .storage: self.logger.warning("启动凭据存储不可用")
                    case .invalidResponse: self.logger.warning("启动响应结构无效")
                    case .encryption: self.logger.warning("启动加密响应验证失败")
                    case .signingConfiguration: self.logger.warning("启动签名配置缺失")
                    case .network: self.logger.warning("启动网络连接失败")
                    default: self.logger.warning("启动请求失败")
                    }
                } else {
                    self.logger.warning("启动配置加载失败")
                }
            }
        }
        pending = task
        await task.value
    }

    private func loadConfiguration(refresh: Bool) async throws -> GatewayBootstrap {
        do {
            return try await gateway.configuration(refresh: refresh)
        } catch where !Task.isCancelled && (error is CancellationError ||
                                            (!isReady && (error as? APIError)?.isTemporaryStartupFailure == true)) {
            // 等旧凭据请求完全结束，用当前身份重新获取快照。
            try await Task.sleep(for: .milliseconds(450))
            return try await gateway.configuration(refresh: refresh)
        }
    }
}

private struct StartupInterruptedError: LocalizedError {
    var errorDescription: String? { "首页初始化中断，请重试" }
}

private extension APIError {
    var isTemporaryStartupFailure: Bool {
        switch self {
        case .network: true
        case .server(let status, _, _, _, _): !blocksStartup && [502, 503, 504].contains(status)
        default: false
        }
    }
}

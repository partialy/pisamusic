import Foundation
import Observation

/// 应用级三方音乐账号状态仓库：
/// - 真实模式使用 Keychain 加密保存各平台凭据（`ThirdPartyVaultStore`），无硬编码假账号；
/// - 隔离边界对齐 Android：KG / WY / KL 设备全局共享，QQ / 咪咕 / 5sing / 千千按 Pisa 系统账号隔离；
/// - 预览模式（`mock: true`）仅供 SwiftUI Canvas / Debug 预览使用，不写入真实 Keychain。
@Observable
final class ThirdPartyAccountStore {
    let isMock: Bool
    @ObservationIgnored let vaultStore: ThirdPartyVaultStore?
    @ObservationIgnored let kgClient: KGNativeAuthClient?
    @ObservationIgnored let proxyClient: ThirdPartyProxyAuthClient?
    @ObservationIgnored private let validator: ThirdPartyAccountValidator?

    var autoRefresh: Bool {
        didSet {
            guard !isMock else { return }
            PreferenceStore.shared.set(autoRefresh, for: PreferenceKeys.thirdPartyAutoRefresh)
        }
    }

    private(set) var lastRefresh: Date?
    private(set) var lastResult: String = "暂无"
    private(set) var accounts: [ThirdPartyProvider: ThirdPartyAccount] = [:]
    private(set) var checkingProviders: Set<ThirdPartyProvider> = []
    private(set) var isRefreshing = false
    private(set) var importedPlaylistIDs: Set<String> = []
    private(set) var lastError: String?

    @ObservationIgnored private var sessions: [ThirdPartyProvider: ThirdPartyStoredSession] = [:]
    @ObservationIgnored private var activeAccountID: String?
    @ObservationIgnored private var lastResumeValidationAt: Date?
    @ObservationIgnored private var lastValidationSignature: String?
    @ObservationIgnored private var isValidatingAll = false

    init(mock: Bool = true, services: PisaNetworkServices? = nil, initialAccountID: String? = nil) {
        self.isMock = mock || services == nil
        self.activeAccountID = initialAccountID
        if self.isMock {
            self.vaultStore = nil
            self.kgClient = nil
            self.proxyClient = nil
            self.validator = nil
            self.autoRefresh = true
            self.accounts = [
                .kg: .init(nickname: "酷狗听友", validity: .valid, isVIP: true),
                .wy: .init(nickname: "云音乐听友", validity: .expired, isVIP: false),
                .kl: .init(nickname: "概念版听友", validity: .unchecked, isVIP: false)
            ]
        } else {
            let resolved = services!
            self.vaultStore = ThirdPartyVaultStore(vault: resolved.vault)
            self.kgClient = KGNativeAuthClient()
            self.proxyClient = ThirdPartyProxyAuthClient(gateway: resolved.gateway)
            self.validator = ThirdPartyAccountValidator(gateway: resolved.gateway)
            self.autoRefresh = PreferenceStore.shared.value(PreferenceKeys.thirdPartyAutoRefresh)
            let lastTs = PreferenceStore.shared.value(PreferenceKeys.thirdPartyLastRefreshAt)
            self.lastRefresh = lastTs > 0 ? Date(timeIntervalSince1970: lastTs) : nil
            self.lastResult = PreferenceStore.shared.value(PreferenceKeys.thirdPartyLastResult)
            reloadSessions()
        }
    }

    var importProviders: [ThirdPartyProvider] {
        ThirdPartyProvider.allCases.filter { $0.supportsPlaylistImport && accounts[$0]?.validity == .valid }
    }

    func cookie(for provider: ThirdPartyProvider) -> String? {
        sessions[provider]?.cookie
    }

    func status(for provider: ThirdPartyProvider) -> String {
        guard let account = accounts[provider] else { return "未登录" }
        if account.isWebOnly { return "已保存" }
        switch account.validity {
        case .valid: return "已登录"
        case .expired: return "已过期"
        case .unchecked: return "未校验"
        }
    }

    func configureAccountScope(userID: String?) {
        guard !isMock else { return }
        guard activeAccountID != userID else { return }
        activeAccountID = userID
        lastResumeValidationAt = nil
        lastValidationSignature = nil
        reloadSessions()
    }

    private func reloadSessions() {
        guard let vaultStore else { return }
        var loaded: [ThirdPartyProvider: ThirdPartyStoredSession] = [:]
        var ui: [ThirdPartyProvider: ThirdPartyAccount] = [:]
        for provider in ThirdPartyProvider.allCases {
            if let session = vaultStore.loadSession(for: provider, accountID: activeAccountID) {
                loaded[provider] = session
                ui[provider] = makeUIAccount(from: session)
            }
        }
        sessions = loaded
        accounts = ui
    }

    private func currentValidationSignature() -> String {
        ThirdPartyProvider.allCases.compactMap { provider in
            guard let session = sessions[provider] else { return nil }
            return "\(provider.sourceKey):\(session.revision):\(session.cookieFingerprint)"
        }.joined(separator: "|")
    }

    private func makeUIAccount(from session: ThirdPartyStoredSession) -> ThirdPartyAccount {
        let name = session.profile.nickname
            ?? session.profile.username
            ?? session.profile.userID.map { "\(session.provider.title) (\($0.suffix(4)))" }
            ?? session.provider.title
        return ThirdPartyAccount(
            nickname: session.provider.isWebOnlyPlatform ? session.provider.title : name,
            avatarURL: session.profile.avatarURL.flatMap(URL.init(string:)),
            validity: session.validity,
            isVIP: session.provider.isWebOnlyPlatform ? nil : session.profile.isVIP,
            isWebOnly: session.provider.isWebOnlyPlatform
        )
    }

    // MARK: - 登录落库

    func signIn(_ provider: ThirdPartyProvider) {
        guard isMock else { return }
        accounts[provider] = .init(nickname: "\(provider.title)听友", validity: .valid, isVIP: provider == .kg || provider == .wy)
    }

    func commitAuthorized(_ payload: ThirdPartyAuthorizedPayload, skipInitialValidation: Bool = false) async throws {
        guard !isMock, let vaultStore else {
            signIn(payload.provider)
            return
        }
        let capturedAccountID = activeAccountID
        let fingerprint = ThirdPartyCookiePolicy.sha256Hex(payload.cookie)
        let prevRev = sessions[payload.provider]?.revision ?? 0
        var session = ThirdPartyStoredSession(
            provider: payload.provider,
            cookie: payload.cookie,
            profile: payload.profile,
            validity: payload.validity,
            cookieFingerprint: fingerprint,
            updatedAt: .now,
            validatedAt: payload.validity == .valid ? .now : nil,
            nextRefreshAt: payload.provider.supportsAutoRefresh
                ? ThirdPartyAccountValidator.scheduleNextRefresh(provider: payload.provider, cookie: payload.cookie)
                : nil,
            revision: prevRev + 1
        )
        try vaultStore.saveSession(session, accountID: capturedAccountID)
        sessions[payload.provider] = session
        accounts[payload.provider] = makeUIAccount(from: session)
        lastValidationSignature = nil

        // 核心平台登录完成后立刻校验一次资料与 VIP（网页登录已校验过时跳过重复请求）
        if !skipInitialValidation, payload.provider.isCorePlatform, let validator {
            checkingProviders.insert(payload.provider)
            defer { checkingProviders.remove(payload.provider) }
            if let outcome = try? await validator.validate(session),
               activeAccountID == capturedAccountID,
               sessions[payload.provider]?.revision == session.revision {
                session.validity = outcome.validity
                session.profile = outcome.profile
                session.validatedAt = .now
                session.nextRefreshAt = outcome.nextRefreshAt ?? session.nextRefreshAt
                session.updatedAt = .now
                try? vaultStore.saveSession(session, accountID: capturedAccountID)
                sessions[payload.provider] = session
                accounts[payload.provider] = makeUIAccount(from: session)
            }
        }
    }

    func importWebCookie(provider: ThirdPartyProvider, cookieMap: [String: String], localStorage: [String: String] = [:]) async throws {
        guard !isMock else {
            signIn(provider)
            return
        }
        let capturedAccountID = activeAccountID
        switch provider {
        case .wy:
            let rawPairs = cookieMap.map { "\($0.key)=\($0.value)" }
            guard let sanitized = ThirdPartyCookiePolicy.buildSanitizedWYCookie(from: rawPairs) else {
                throw ThirdPartyAuthError.invalidInput("未检测到有效的网易云登录凭据（MUSIC_U），请先完成网页登录")
            }
            let session = ThirdPartyStoredSession(
                provider: .wy,
                cookie: sanitized,
                profile: .init(),
                validity: .unchecked,
                cookieFingerprint: ThirdPartyCookiePolicy.sha256Hex(sanitized),
                updatedAt: .now,
                validatedAt: nil,
                nextRefreshAt: nil,
                revision: (sessions[.wy]?.revision ?? 0) + 1
            )
            guard let validator else { throw ThirdPartyAuthError.gatewayUnavailable("网易云校验服务不可用") }
            let outcome = try await validator.validate(session)
            guard activeAccountID == capturedAccountID else { return }
            guard outcome.validity == .valid else {
                throw ThirdPartyAuthError.expired("网页登录凭据已失效或未完成登录，请重试")
            }
            try await commitAuthorized(.init(provider: .wy, cookie: sanitized, profile: outcome.profile, validity: .valid), skipInitialValidation: true)

        case .qq:
            guard let normalized = ThirdPartyCookiePolicy.pickQQWebCookie(from: cookieMap) else {
                throw ThirdPartyAuthError.invalidInput("未检测到有效的 QQ 音乐登录凭据，请先完成网页登录")
            }
            let session = ThirdPartyStoredSession(
                provider: .qq,
                cookie: normalized.cookie,
                profile: .init(userID: normalized.userID, loginType: normalized.loginType),
                validity: .unchecked,
                cookieFingerprint: ThirdPartyCookiePolicy.sha256Hex(normalized.cookie),
                updatedAt: .now,
                validatedAt: nil,
                nextRefreshAt: nil,
                revision: (sessions[.qq]?.revision ?? 0) + 1
            )
            guard let validator else { throw ThirdPartyAuthError.gatewayUnavailable("QQ 音乐校验服务不可用") }
            let outcome = try await validator.validate(session)
            guard activeAccountID == capturedAccountID else { return }
            guard outcome.validity == .valid else {
                throw ThirdPartyAuthError.expired("QQ 网页登录凭据已失效，请重试")
            }
            try await commitAuthorized(.init(provider: .qq, cookie: normalized.cookie, profile: outcome.profile, validity: .valid), skipInitialValidation: true)

        case .migu, .fivesing, .qianqian:
            guard let validated = WebMusicLoginSpec.validateWebOnlyCookie(provider: provider, cookieMap: cookieMap, localStorage: localStorage) else {
                throw ThirdPartyAuthError.invalidInput("未检测到有效登录凭据，请先完成网页登录后再导入")
            }
            try await commitAuthorized(.init(
                provider: provider,
                cookie: validated.cookie,
                profile: .init(userID: validated.userID),
                validity: .unchecked
            ), skipInitialValidation: true)

        default:
            throw ThirdPartyAuthError.invalidInput("该平台不支持网页登录导入")
        }
    }

    // MARK: - 校验与刷新（同会话 60s 防抖 + 并发校验 + 到期自动续期 + 6h 退避）

    func validateOnAppear() async {
        guard !isMock, !isValidatingAll, !isRefreshing else { return }
        let targets = ThirdPartyProvider.allCases.filter { $0.isCorePlatform && sessions[$0] != nil }
        guard !targets.isEmpty else { return }

        let signature = currentValidationSignature()
        if signature == lastValidationSignature,
           let last = lastResumeValidationAt,
           Date().timeIntervalSince(last) < 60 {
            return
        }

        lastError = nil
        isValidatingAll = true
        defer { isValidatingAll = false }

        let now = Date()
        let dueRefreshTargets: Set<ThirdPartyProvider>
        if autoRefresh {
            dueRefreshTargets = Set(targets.filter { provider in
                guard provider.supportsAutoRefresh,
                      let session = sessions[provider],
                      session.validity != .expired else { return false }
                guard let nextAt = session.nextRefreshAt else { return false }
                return now >= nextAt
            })
        } else {
            dueRefreshTargets = []
        }

        var success = 0
        var expired = 0
        var failedProviders: [ThirdPartyProvider] = []
        var didRefreshAny = !dueRefreshTargets.isEmpty

        await withTaskGroup(of: (ThirdPartyProvider, CheckOutcome).self) { group in
            for provider in targets {
                let shouldRefresh = dueRefreshTargets.contains(provider)
                group.addTask { @MainActor in
                    let outcome = shouldRefresh
                        ? await self.performRefresh(provider, isAuto: true)
                        : await self.performValidate(provider)
                    return (provider, outcome)
                }
            }
            for await (provider, outcome) in group {
                switch outcome {
                case .success: success += 1
                case .expired: expired += 1
                case .network: failedProviders.append(provider)
                case .skipped: break
                }
            }
        }

        if failedProviders.isEmpty {
            lastResumeValidationAt = .now
            lastValidationSignature = currentValidationSignature()
        }
        if didRefreshAny {
            recordRefreshSummary(success: success, expired: expired, failedProviders: failedProviders)
        } else if !failedProviders.isEmpty {
            lastError = "网络错误，状态更新失败"
        }
    }

    @discardableResult
    func refresh(_ provider: ThirdPartyProvider? = nil) async -> (success: Int, expired: Int, failedProviders: [ThirdPartyProvider]) {
        guard !isRefreshing else { return (0, 0, []) }
        if isMock {
            let targets = provider.map { [$0] } ?? ThirdPartyProvider.allCases
            var success = 0
            var expired = 0
            for source in targets {
                guard var account = accounts[source] else { continue }
                if account.validity == .expired { expired += 1 }
                else {
                    account.validity = .valid
                    accounts[source] = account
                    success += 1
                }
            }
            if success + expired > 0 {
                lastRefresh = .now
                lastResult = expired == 0 ? "成功" : "\(success) 成功 / \(expired) 过期"
            }
            return (success, expired, [])
        }

        let targets: [ThirdPartyProvider] = provider.map { [$0] } ?? ThirdPartyProvider.allCases.filter { $0.isCorePlatform && sessions[$0] != nil }
        guard !targets.isEmpty else { return (0, 0, []) }
        isRefreshing = true
        defer { isRefreshing = false }

        var success = 0
        var expired = 0
        var failedProviders: [ThirdPartyProvider] = []

        await withTaskGroup(of: (ThirdPartyProvider, CheckOutcome).self) { group in
            for source in targets {
                group.addTask { @MainActor in
                    let outcome = await self.performRefresh(source, isAuto: false)
                    return (source, outcome)
                }
            }
            for await (source, outcome) in group {
                switch outcome {
                case .success: success += 1
                case .expired: expired += 1
                case .network: failedProviders.append(source)
                case .skipped: break
                }
            }
        }
        recordRefreshSummary(success: success, expired: expired, failedProviders: failedProviders)
        return (success, expired, failedProviders)
    }

    private enum CheckOutcome: Sendable { case success, expired, network, skipped }

    private func performValidate(_ provider: ThirdPartyProvider) async -> CheckOutcome {
        guard provider.isCorePlatform, let validator, let vaultStore, let snapshot = sessions[provider] else { return .skipped }
        let capturedAccountID = activeAccountID
        checkingProviders.insert(provider)
        defer { checkingProviders.remove(provider) }
        do {
            let outcome = try await validator.validate(snapshot)
            guard activeAccountID == capturedAccountID,
                  sessions[provider]?.revision == snapshot.revision else { return .skipped }
            var updated = snapshot
            updated.validity = outcome.validity
            updated.profile = outcome.profile
            updated.validatedAt = .now
            if let nextAt = outcome.nextRefreshAt { updated.nextRefreshAt = nextAt }
            updated.updatedAt = .now
            try? vaultStore.saveSession(updated, accountID: capturedAccountID)
            sessions[provider] = updated
            accounts[provider] = makeUIAccount(from: updated)
            return outcome.validity == .valid ? .success : .expired
        } catch is CancellationError {
            return .skipped
        } catch {
            // 网络异常保留原 validity 与 Cookie，绝不误清登录态。
            return .network
        }
    }

    private func performRefresh(_ provider: ThirdPartyProvider, isAuto: Bool) async -> CheckOutcome {
        guard provider.isCorePlatform, let validator, let vaultStore, let snapshot = sessions[provider] else { return .skipped }
        let capturedAccountID = activeAccountID
        checkingProviders.insert(provider)
        defer { checkingProviders.remove(provider) }
        do {
            let outcome = try await validator.refresh(snapshot)
            guard activeAccountID == capturedAccountID,
                  sessions[provider]?.revision == snapshot.revision else { return .skipped }
            var updated = snapshot
            if let newCookie = outcome.updatedCookie {
                updated.cookie = newCookie
                updated.cookieFingerprint = ThirdPartyCookiePolicy.sha256Hex(newCookie)
            }
            updated.validity = outcome.validity
            updated.profile = outcome.profile
            updated.validatedAt = .now
            updated.nextRefreshAt = outcome.validity == .expired ? .distantFuture : (outcome.nextRefreshAt ?? updated.nextRefreshAt)
            updated.updatedAt = .now
            try? vaultStore.saveSession(updated, accountID: capturedAccountID)
            sessions[provider] = updated
            accounts[provider] = makeUIAccount(from: updated)
            return outcome.validity == .valid ? .success : .expired
        } catch is CancellationError {
            return .skipped
        } catch {
            guard activeAccountID == capturedAccountID,
                  sessions[provider]?.revision == snapshot.revision else { return .skipped }
            if isAuto {
                var backoff = snapshot
                backoff.nextRefreshAt = .now.addingTimeInterval(6 * 3600)
                try? vaultStore.saveSession(backoff, accountID: capturedAccountID)
                sessions[provider] = backoff
            }
            // 对齐 Android `refreshQq`：QQ 续期失败后仍校验原凭据刷新资料/状态，但结果仍上报失败。
            if provider == .qq {
                _ = await performValidate(.qq)
            }
            return .network
        }
    }

    private func recordRefreshSummary(success: Int, expired: Int, failedProviders: [ThirdPartyProvider]) {
        let now = Date()
        lastRefresh = now
        if !failedProviders.isEmpty {
            let names = failedProviders.map { $0.title }.joined(separator: "、")
            lastResult = "失败"
            lastError = "刷新失败：\(names)"
        } else if expired > 0 {
            lastResult = "\(success) 成功 / \(expired) 过期"
            lastError = nil
        } else if success > 0 {
            lastResult = "成功"
            lastError = nil
        }
        guard !isMock else { return }
        PreferenceStore.shared.set(now.timeIntervalSince1970, for: PreferenceKeys.thirdPartyLastRefreshAt)
        PreferenceStore.shared.set(lastResult, for: PreferenceKeys.thirdPartyLastResult)
    }

    func clear(_ provider: ThirdPartyProvider? = nil) {
        let targets = provider.map { [$0] } ?? ThirdPartyProvider.allCases
        for source in targets {
            sessions.removeValue(forKey: source)
            accounts.removeValue(forKey: source)
            vaultStore?.removeSession(for: source, accountID: activeAccountID)
        }
        lastValidationSignature = nil
    }

    func markImported(_ id: String) {
        importedPlaylistIDs.insert(id)
    }
}

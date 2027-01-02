import Foundation
import Observation

/// 应用级三方账号状态仓库，窗口共享同一份会话及操作状态。
@Observable
final class ThirdPartyAccountStore {
    let isMock: Bool
    @ObservationIgnored let vaultStore: ThirdPartyVaultStore?
    @ObservationIgnored let kgClient: KGNativeAuthClient?
    @ObservationIgnored private let gateway: MusicGatewayClient?
    @ObservationIgnored private let validator: ThirdPartyAccountValidator?
    @ObservationIgnored private let account: AccountSessionStore?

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
    private(set) var isLoading = false

    @ObservationIgnored private var sessions: [ThirdPartyProvider: ThirdPartyStoredSession] = [:]
    @ObservationIgnored private var activeAccountID: String?
    @ObservationIgnored private var identityGeneration: Int
    @ObservationIgnored private var loaded = false
    @ObservationIgnored private var loadTask: Task<Void, Never>?
    @ObservationIgnored private var lastResumeValidationAt: Date?
    @ObservationIgnored private var lastValidationSignature: String?

    @ObservationIgnored private var loginAttempts: [ThirdPartyProvider: ThirdPartyLoginAttempt] = [:]
    @ObservationIgnored private var operations: [ThirdPartyProvider: ThirdPartyWorkToken] = [:]
    @ObservationIgnored private var checks: [ThirdPartyProvider: Task<CheckOutcome, Never>] = [:]
    @ObservationIgnored private var writes: [ThirdPartyProvider: (UUID, Task<Void, Error>)] = [:]
    @ObservationIgnored private var clearing: Set<ThirdPartyProvider> = []
    @ObservationIgnored private var batch: (UUID, Task<BatchResult, Never>)?

    init(mock: Bool = true, services: PisaNetworkServices? = nil, account: AccountSessionStore? = nil) {
        isMock = mock || services == nil
        self.account = account
        activeAccountID = account?.userID
        identityGeneration = account?.identityGeneration ?? 0
        if isMock {
            vaultStore = nil
            kgClient = nil
            gateway = nil
            validator = nil
            autoRefresh = true
            accounts = [
                .kg: .init(nickname: "酷狗听友", validity: .valid, isVIP: true),
                .wy: .init(nickname: "云音乐听友", validity: .expired, isVIP: false),
                .kl: .init(nickname: "概念版听友", validity: .unchecked, isVIP: false)
            ]
            loaded = true
        } else if let services {
            vaultStore = ThirdPartyVaultStore(vault: services.vault)
            kgClient = KGNativeAuthClient()
            gateway = services.gateway
            validator = ThirdPartyAccountValidator(gateway: services.gateway)
            autoRefresh = PreferenceStore.shared.value(PreferenceKeys.thirdPartyAutoRefresh)
            let lastTs = PreferenceStore.shared.value(PreferenceKeys.thirdPartyLastRefreshAt)
            lastRefresh = lastTs > 0 ? Date(timeIntervalSince1970: lastTs) : nil
            lastResult = PreferenceStore.shared.value(PreferenceKeys.thirdPartyLastResult)
        } else {
            fatalError("缺少三方账号服务")
        }
    }

    var importProviders: [ThirdPartyProvider] {
        ThirdPartyProvider.allCases.filter { $0.supportsPlaylistImport && accounts[$0]?.validity == .valid }
    }

    func cookie(for provider: ThirdPartyProvider) -> String? {
        guard identityGeneration == (account?.identityGeneration ?? 0) else { return nil }
        return sessions[provider]?.cookie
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

    /// 账号正式变更时同步作废旧操作，再从后台载入新身份的 Keychain 快照。
    func accountDidChange() {
        guard !isMock, identityGeneration != (account?.identityGeneration ?? 0) else { return }
        identityGeneration = account?.identityGeneration ?? 0
        activeAccountID = account?.userID
        loadTask?.cancel()
        loadTask = nil
        batch?.1.cancel()
        batch = nil
        for attempt in loginAttempts.values { attempt.cancel() }
        for token in operations.values { token.cancel() }
        for task in checks.values { task.cancel() }
        loginAttempts.removeAll()
        operations.removeAll()
        checks.removeAll()
        clearing.removeAll()
        checkingProviders.removeAll()
        isRefreshing = false
        loaded = false
        isLoading = false
        sessions = sessions.filter { !$0.key.isAccountScoped }
        accounts = accounts.filter { !$0.key.isAccountScoped }
        importedPlaylistIDs.removeAll()
        lastError = nil
        lastResumeValidationAt = nil
        lastValidationSignature = nil
        Task { await restore() }
    }

    func restore() async {
        accountDidChange()
        guard !loaded, let vaultStore else { return }
        if let loadTask { await loadTask.value; return }
        let generation = identityGeneration
        let accountID = activeAccountID
        let pendingWrites = writes.values.map(\.1)
        isLoading = true
        let task = Task {
            defer {
                if generation == identityGeneration {
                    isLoading = false
                    loadTask = nil
                }
            }
            for write in pendingWrites { _ = await write.result }
            do {
                let loadedSessions = try await vaultStore.loadSessions(accountID: accountID)
                try Task.checkCancellation()
                guard generation == identityGeneration else { return }
                sessions = loadedSessions
                accounts = loadedSessions.mapValues(makeUIAccount)
                loaded = true
                lastError = nil
            } catch is CancellationError {
                return
            } catch {
                if generation == identityGeneration { lastError = error.localizedDescription }
            }
        }
        loadTask = task
        await task.value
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

    private func currentValidationSignature() -> String {
        ThirdPartyProvider.allCases.compactMap { provider in
            guard let session = sessions[provider] else { return nil }
            return "\(provider.sourceKey):\(session.revision):\(session.cookieFingerprint)"
        }.joined(separator: "|")
    }

    // MARK: - 登录与凭据提交

    func beginLogin(_ provider: ThirdPartyProvider) -> ThirdPartyLoginAttempt? {
        accountDidChange()
        guard !clearing.contains(provider) else { return nil }
        invalidate(provider)
        let attempt = ThirdPartyLoginAttempt(provider: provider, accountID: activeAccountID,
                                             identityGeneration: identityGeneration, gateway: gateway)
        loginAttempts[provider] = attempt
        operations[provider] = attempt.token
        return attempt
    }

    func cancelLogin(_ attempt: ThirdPartyLoginAttempt) {
        attempt.cancel()
        guard loginAttempts[attempt.provider] === attempt else { return }
        loginAttempts[attempt.provider] = nil
        if operations[attempt.provider] === attempt.token {
            checkingProviders.remove(attempt.provider)
        }
    }

    private func invalidate(_ provider: ThirdPartyProvider) {
        loginAttempts.removeValue(forKey: provider)?.cancel()
        operations.removeValue(forKey: provider)?.cancel()
        checks.removeValue(forKey: provider)?.cancel()
        checkingProviders.remove(provider)
    }

    private func requireCurrent(_ token: ThirdPartyWorkToken, provider: ThirdPartyProvider, generation: Int) throws {
        try token.check()
        guard generation == identityGeneration,
              generation == (account?.identityGeneration ?? 0),
              operations[provider] === token else { throw CancellationError() }
    }

    func signIn(_ provider: ThirdPartyProvider) {
        guard isMock else { return }
        accounts[provider] = .init(nickname: "\(provider.title)听友", validity: .valid, isVIP: provider == .kg || provider == .wy)
    }

    func commitAuthorized(_ payload: ThirdPartyAuthorizedPayload, attempt: ThirdPartyLoginAttempt) async throws {
        guard attempt.provider == payload.provider else { throw CancellationError() }
        try requireCurrent(attempt.token, provider: payload.provider, generation: attempt.identityGeneration)
        if isMock { signIn(payload.provider); return }
        await restore()
        try requireCurrent(attempt.token, provider: payload.provider, generation: attempt.identityGeneration)
        guard loaded, let validator else { throw APIError.storage }
        let provider = payload.provider
        var session = ThirdPartyStoredSession(
            provider: provider,
            cookie: payload.cookie,
            profile: payload.profile,
            validity: payload.validity,
            cookieFingerprint: ThirdPartyCookiePolicy.sha256Hex(payload.cookie),
            updatedAt: .now,
            validatedAt: payload.validity == .valid ? .now : nil,
            nextRefreshAt: ThirdPartyAccountValidator.scheduleNextRefresh(provider: provider, cookie: payload.cookie),
            revision: (sessions[provider]?.revision ?? 0) + 1
        )
        checkingProviders.insert(provider)
        defer {
            if operations[provider] === attempt.token { checkingProviders.remove(provider) }
        }
        if provider.isCorePlatform {
            do {
                let outcome = try await validator.validate(session)
                try requireCurrent(attempt.token, provider: provider, generation: attempt.identityGeneration)
                guard outcome.validity == .valid else {
                    throw ThirdPartyAuthError.expired("登录凭据已失效，请重新登录")
                }
                apply(outcome, to: &session)
            } catch is CancellationError {
                throw CancellationError()
            } catch let error as ThirdPartyAuthError {
                // 酷狗官方已返回授权凭据时，临时校验失败保留待校验状态。
                guard provider.kgProfile != nil else { throw error }
                switch error {
                case .network, .gatewayUnavailable: break
                default: throw error
                }
            } catch {
                guard provider.kgProfile != nil else { throw error }
            }
        }
        try await persist(session, accountID: attempt.accountID, generation: attempt.identityGeneration, token: attempt.token)
        lastValidationSignature = nil
    }

    func importWebCookie(attempt: ThirdPartyLoginAttempt, cookieMap: [String: String], localStorage: [String: String] = [:]) async throws {
        let provider = attempt.provider
        try requireCurrent(attempt.token, provider: provider, generation: attempt.identityGeneration)
        if isMock { signIn(provider); return }
        let payload: ThirdPartyAuthorizedPayload
        switch provider {
        case .wy:
            let rawPairs = cookieMap.map { "\($0.key)=\($0.value)" }
            guard let cookie = ThirdPartyCookiePolicy.buildSanitizedWYCookie(from: rawPairs) else {
                throw ThirdPartyAuthError.invalidInput("未检测到有效的网易云登录凭据（MUSIC_U），请先完成网页登录")
            }
            payload = .init(provider: provider, cookie: cookie, profile: .init(), validity: .unchecked)
        case .qq:
            guard let normalized = ThirdPartyCookiePolicy.pickQQWebCookie(from: cookieMap) else {
                throw ThirdPartyAuthError.invalidInput("未检测到有效的 QQ 音乐登录凭据，请先完成网页登录")
            }
            payload = .init(provider: provider, cookie: normalized.cookie,
                            profile: .init(userID: normalized.userID, loginType: normalized.loginType), validity: .unchecked)
        case .migu, .fivesing, .qianqian:
            guard let validated = WebMusicLoginSpec.validateWebOnlyCookie(provider: provider, cookieMap: cookieMap, localStorage: localStorage) else {
                throw ThirdPartyAuthError.invalidInput("未检测到有效登录凭据，请先完成网页登录后再导入")
            }
            payload = .init(provider: provider, cookie: validated.cookie, profile: .init(userID: validated.userID), validity: .unchecked)
        default:
            throw ThirdPartyAuthError.invalidInput("该平台不支持网页登录导入")
        }
        try await commitAuthorized(payload, attempt: attempt)
    }

    /// 同一平台的 Keychain 修改按序执行，旧写入不能晚于清除或新登录完成。
    private func persist(_ session: ThirdPartyStoredSession, accountID: String?, generation: Int, token: ThirdPartyWorkToken) async throws {
        guard let vaultStore else { throw APIError.storage }
        let provider = session.provider
        while let previous = writes[provider] {
            _ = await previous.1.result
            if writes[provider]?.0 == previous.0 { writes[provider] = nil }
            try requireCurrent(token, provider: provider, generation: generation)
        }
        try requireCurrent(token, provider: provider, generation: generation)
        let task = Task {
            try await vaultStore.saveSession(session, accountID: accountID, token: token)
            // 写入成功是提交点；在释放该平台的写入槽位之前发布已保存的状态。
            if generation == identityGeneration {
                sessions[provider] = session
                accounts[provider] = makeUIAccount(from: session)
            }
        }
        writes[provider] = (token.id, task)
        defer { if writes[provider]?.0 == token.id { writes[provider] = nil } }
        try await task.value
        try requireCurrent(token, provider: provider, generation: generation)
    }

    // MARK: - 校验与续期

    private enum CheckOutcome: Sendable { case success, expired, failed, skipped }
    private typealias BatchResult = (success: Int, expired: Int, failedProviders: [ThirdPartyProvider])

    func validateOnAppear() async {
        await restore()
        guard !isMock, loaded, batch == nil else { return }
        let targets = ThirdPartyProvider.allCases.filter { $0.isCorePlatform && sessions[$0] != nil }
        guard !targets.isEmpty else { return }
        let signature = currentValidationSignature()
        if signature == lastValidationSignature, let last = lastResumeValidationAt, Date().timeIntervalSince(last) < 60 { return }
        let now = Date()
        let due = Set(targets.filter { provider in
            guard autoRefresh, provider.supportsAutoRefresh, let session = sessions[provider],
                  session.validity != .expired, let next = session.nextRefreshAt else { return false }
            return now >= next
        })
        _ = await runBatch(targets, renew: due, automatic: true)
    }

    @discardableResult
    func refresh(_ provider: ThirdPartyProvider? = nil) async -> (success: Int, expired: Int, failedProviders: [ThirdPartyProvider]) {
        await restore()
        if isMock {
            var success = 0
            var expired = 0
            for source in provider.map({ [$0] }) ?? ThirdPartyProvider.allCases {
                guard var item = accounts[source] else { continue }
                if item.validity == .expired { expired += 1 }
                else { item.validity = .valid; accounts[source] = item; success += 1 }
            }
            if success + expired > 0 { recordRefreshSummary(success: success, expired: expired, failedProviders: []) }
            return (success, expired, [])
        }
        guard loaded else { return (0, 0, provider.map { [$0] } ?? ThirdPartyProvider.allCases.filter(\.isCorePlatform)) }
        if let batch { return await batch.1.value }
        let targets = (provider.map { [$0] } ?? ThirdPartyProvider.allCases).filter { $0.isCorePlatform && sessions[$0] != nil }
        guard !targets.isEmpty else { return (0, 0, []) }
        return await runBatch(targets, renew: Set(targets), automatic: false)
    }

    private func runBatch(_ targets: [ThirdPartyProvider], renew: Set<ThirdPartyProvider>, automatic: Bool) async -> BatchResult {
        if let batch { return await batch.1.value }
        let id = UUID()
        let generation = identityGeneration
        isRefreshing = true
        lastError = nil
        let task = Task<BatchResult, Never> {
            var result: BatchResult = (0, 0, [])
            var skipped = false
            await withTaskGroup(of: (ThirdPartyProvider, CheckOutcome).self) { group in
                for provider in targets {
                    group.addTask { @MainActor in
                        (provider, await self.check(provider, renew: renew.contains(provider), automatic: automatic, generation: generation))
                    }
                }
                for await (provider, outcome) in group {
                    switch outcome {
                    case .success: result.success += 1
                    case .expired: result.expired += 1
                    case .failed: result.failedProviders.append(provider)
                    case .skipped: skipped = true
                    }
                }
            }
            guard generation == identityGeneration, batch?.0 == id, !Task.isCancelled else { return (0, 0, []) }
            if !skipped && result.failedProviders.isEmpty {
                lastResumeValidationAt = .now
                lastValidationSignature = currentValidationSignature()
            }
            if !renew.isEmpty && (result.success + result.expired > 0 || !result.failedProviders.isEmpty) {
                recordRefreshSummary(success: result.success, expired: result.expired, failedProviders: result.failedProviders)
            } else if !result.failedProviders.isEmpty {
                lastError = "状态更新失败，请重试"
            }
            return result
        }
        batch = (id, task)
        let result = await task.value
        if batch?.0 == id { batch = nil; isRefreshing = false }
        return result
    }

    private func check(_ provider: ThirdPartyProvider, renew: Bool, automatic: Bool, generation: Int) async -> CheckOutcome {
        guard generation == identityGeneration, !Task.isCancelled, !clearing.contains(provider),
              loginAttempts[provider]?.isActive != true, writes[provider] == nil,
              let snapshot = sessions[provider], let validator else { return .skipped }
        if let task = checks[provider] { return await task.value }
        let token = ThirdPartyWorkToken()
        operations[provider]?.cancel()
        operations[provider] = token
        checkingProviders.insert(provider)
        let accountID = activeAccountID
        let task = Task<CheckOutcome, Never> {
            defer {
                if operations[provider] === token {
                    checks[provider] = nil
                    checkingProviders.remove(provider)
                }
            }
            do {
                let outcome = try await (renew ? validator.refresh(snapshot) : validator.validate(snapshot))
                try requireCurrent(token, provider: provider, generation: generation)
                var updated = snapshot
                apply(outcome, to: &updated)
                if renew && outcome.validity == .expired { updated.nextRefreshAt = .distantFuture }
                try await persist(updated, accountID: accountID, generation: generation, token: token)
                return outcome.validity == .valid ? .success : .expired
            } catch is CancellationError {
                return .skipped
            } catch {
                guard !token.isCancelled, generation == identityGeneration else { return .skipped }
                // 保存失败保留内存与原记录一致，明确报告失败。
                if let apiError = error as? APIError, case .storage = apiError { return .failed }
                if renew {
                    var updated = snapshot
                    if provider == .qq {
                        if let outcome = try? await validator.validate(snapshot) { apply(outcome, to: &updated) }
                    }
                    if automatic { updated.nextRefreshAt = .now.addingTimeInterval(6 * 3600) }
                    if updated != snapshot {
                        do { try await persist(updated, accountID: accountID, generation: generation, token: token) }
                        catch is CancellationError { return .skipped }
                        catch { return .failed }
                    }
                }
                return .failed
            }
        }
        checks[provider] = task
        return await task.value
    }

    private func apply(_ outcome: ThirdPartyAccountValidator.ValidationOutcome, to session: inout ThirdPartyStoredSession) {
        if let cookie = outcome.updatedCookie, cookie != session.cookie {
            session.revision += 1
            session.cookie = cookie
            session.cookieFingerprint = ThirdPartyCookiePolicy.sha256Hex(cookie)
        }
        session.validity = outcome.validity
        session.profile = outcome.profile
        session.validatedAt = .now
        session.nextRefreshAt = outcome.nextRefreshAt ?? session.nextRefreshAt
        session.updatedAt = .now
    }

    private func recordRefreshSummary(success: Int, expired: Int, failedProviders: [ThirdPartyProvider]) {
        let now = Date()
        lastRefresh = now
        if !failedProviders.isEmpty {
            lastResult = "失败"
            lastError = "刷新失败：\(failedProviders.map(\.title).joined(separator: "、"))"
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

    func clear(_ provider: ThirdPartyProvider? = nil) async throws {
        accountDidChange()
        let targets = provider.map { [$0] } ?? ThirdPartyProvider.allCases
        let generation = identityGeneration
        let accountID = activeAccountID
        await restore()
        guard generation == identityGeneration else { throw CancellationError() }
        let actualTargets = targets.filter { !clearing.contains($0) }
        guard actualTargets.count == targets.count else {
            throw ThirdPartyAuthError.protocolError("正在清除凭据，请稍后重试")
        }
        for source in targets { invalidate(source); clearing.insert(source) }
        defer {
            if generation == identityGeneration {
                for source in targets { clearing.remove(source) }
                lastValidationSignature = nil
            }
        }
        var failed = false
        for source in targets {
            guard generation == identityGeneration else { throw CancellationError() }
            if let previous = writes[source] {
                _ = await previous.1.result
                if writes[source]?.0 == previous.0 { writes[source] = nil }
            }
            guard generation == identityGeneration else { throw CancellationError() }
            if let vaultStore {
                let id = UUID()
                let task = Task { try await vaultStore.removeSession(for: source, accountID: accountID) }
                writes[source] = (id, task)
                let outcome = await task.result
                if writes[source]?.0 == id { writes[source] = nil }
                guard generation == identityGeneration else { throw CancellationError() }
                if case .failure = outcome { failed = true; continue }
            }
            sessions.removeValue(forKey: source)
            accounts.removeValue(forKey: source)
        }
        if failed { throw APIError.storage }
    }

    func markImported(_ id: String) { importedPlaylistIDs.insert(id) }
}

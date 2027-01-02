import Foundation
import Observation

/// 窗口级账号状态，真实凭据仅存于当前环境的 Keychain。
@Observable
final class AccountSessionStore {
    private let demoProfile: LibraryProfile
    let services: PisaNetworkServices
    private(set) var details: AccountProfileDetails?
    private var session: ServerAccountSession?
    private var revision = 0
    private(set) var identityGeneration = 0
    @ObservationIgnored var onIdentityChange: (() -> Void)?
    private(set) var listeningSummary: ListeningSummary?
    private(set) var isUpdatingProfile = false
    private var didRestore = false

    private let sessionKey = "account-session-v1"

    init(demoProfile: LibraryProfile, services: PisaNetworkServices = .shared) {
        self.demoProfile = demoProfile
        self.services = services
        if !PreferenceStore.shared.value(revokedKey),
           let cached = try? services.vault.load(ServerAccountSession.self, for: sessionKey), cached.isValid {
            session = cached
            details = AccountProfileDetails(serverUser: cached.user, environment: services.environment)
        }
    }

    private var revokedKey: PreferenceKey<Bool> { PreferenceKeys.signedOut(services.environment) }
    var isSignedIn: Bool { details != nil }
    var hasRealSession: Bool { session != nil }
    var userID: String? { session?.user.id }
    var isValidVIP: Bool {
        guard let user = session?.user, user.vip == true else { return false }
        guard let expiresAt = user.vipExpiresAt else { return false }
        return expiresAt > Int64(Date().timeIntervalSince1970 * 1000)
    }
    var vipLevel: Int? {
        guard isValidVIP else { return nil }
        return session?.user.vipLevel
    }
    var playbackIdentity: PlaybackIdentity {
        .init(userID: userID, token: userCredentials?.userToken, generation: identityGeneration)
    }
    var avatarAsset: String { details?.avatarAsset ?? "AccountAppIcon" }
    var avatarURL: URL? { details?.avatarURL }
    var profile: LibraryProfile {
        guard let details else { return demoProfile }
        return LibraryProfile(
            name: details.nickname,
            signature: details.signature,
            listeningMinutes: hasRealSession ? (listeningSummary?.totalMinutes ?? 0) : demoProfile.listeningMinutes,
            level: hasRealSession ? (listeningSummary?.level.level ?? 0) : demoProfile.level
        )
    }

    /// 后续用户接口通过此快照显式获得当前 JWT；音源网关不会混入账号凭据。
    var userCredentials: APIRequestCredentials? {
        guard let session, session.isValid else { return nil }
        return .init(userToken: session.token)
    }

    func accept(_ result: ServerAccountSession) throws {
        guard result.isValid else { throw APIError.invalidResponse }
        try services.vault.save(result, for: sessionKey)
        PreferenceStore.shared.set(false, for: revokedKey)
        revision += 1
        let identityChanged = session?.user.id != result.user.id
        if identityChanged {
            identityGeneration += 1
            listeningSummary = nil
        }
        session = result
        details = AccountProfileDetails(serverUser: result.user, environment: services.environment)
        if identityChanged { onIdentityChange?() }
    }

    func applyStartup(_ result: StartupAccount, expectedToken: String?) throws {
        guard let expectedToken else {
            if let session, !session.isValid { signOut() }
            return
        }
        guard session?.token == expectedToken else { return }
        switch result.status {
        case "refreshed":
            guard let updated = result.session, updated.user.id == userID else { throw APIError.invalidResponse }
            try accept(updated)
            didRestore = true
        case "expired":
            signOut()
            didRestore = true
        default: break
        }
    }

    /// 冷启动验证已有账号；仅明确的认证失效或封禁清理会话，网络错误保留未过期快照。
    func restore() async {
        guard !didRestore else { return }
        didRestore = true
        guard let cached = session, cached.isValid else { return }
        let expected = revision
        do {
            var updated = cached
            if cached.expiresAt - Int64(Date().timeIntervalSince1970 * 1000) < 24 * 60 * 60 * 1000 {
                updated = try await services.account.refresh(token: cached.token)
            } else {
                updated.user = try await services.account.currentUser(token: cached.token)
            }
            guard !Task.isCancelled, revision == expected else { return }
            try accept(updated)
        } catch let error as APIError {
            guard revision == expected, !Task.isCancelled else { return }
            if error.httpStatus == 401 || error.errorKey == "ACCOUNT_BANNED" { signOut() }
        } catch {}
    }

    #if DEBUG
    /// 仅供显式 Debug 页面预览使用，不生成真实 Token 或持久化会话。
    func signInPreview() {
        guard !isSignedIn else { return }
        details = AccountProfileDetails(nickname: demoProfile.name, signature: demoProfile.signature)
    }
    #endif

    func refreshProfile() async throws {
        guard var cached = session, cached.isValid else { return }
        let expected = revision
        cached.user = try await services.account.currentUser(token: cached.token)
        guard revision == expected, !Task.isCancelled else { return }
        try accept(cached)
    }

    func refreshListening() async throws {
        guard let session, session.isValid else { return }
        let generation = identityGeneration
        let value = try await services.profile.listening(token: session.token)
        guard !Task.isCancelled, generation == identityGeneration else { throw CancellationError() }
        listeningSummary = value
    }

    func saveProfile(_ draft: AccountProfileDetails) async throws {
        guard let saved = details, saved.id == draft.id else { throw APIError.invalidRequest }
        guard hasRealSession else { details = draft; return }
        let patch = draft.patch(from: saved)
        guard !patch.isEmpty else { return }
        try await commitProfile { session, _ in try await services.profile.update(patch, token: session.token) }
    }

    func requestProfileCode(_ contact: AccountContact) async throws -> AccountCodeReceipt {
        guard let session, session.isValid else { throw APIError.invalidRequest }
        let generation = identityGeneration
        let receipt = try await services.profile.sendCode(to: contact, token: session.token)
        guard generation == identityGeneration, !Task.isCancelled else { throw CancellationError() }
        return receipt
    }

    func bindContact(_ contact: AccountContact, code: String) async throws {
        try await commitProfile { session, _ in try await services.profile.bind(contact, code: code, token: session.token) }
    }

    func replaceAvatar(_ image: CompressedUserImage) async throws {
        try await commitProfile { session, validate in
            try await services.profile.uploadAvatar(image, token: session.token, validateSession: validate)
        }
    }

    func resetAvatar() async throws {
        try await commitProfile { session, _ in try await services.profile.update(.init(avatarKey: "default"), token: session.token) }
    }

    func changePassword(current: String, new: String) async throws {
        guard let session, session.isValid, !isUpdatingProfile else { throw APIError.invalidRequest }
        let generation = identityGeneration
        isUpdatingProfile = true
        defer { isUpdatingProfile = false }
        try await services.profile.changePassword(current: current, new: new, token: session.token)
        guard generation == identityGeneration else { throw CancellationError() }
        signOut()
    }

    private func commitProfile(_ operation: (ServerAccountSession, () throws -> Void) async throws -> ServerAccountSession) async throws {
        guard let session, session.isValid, !isUpdatingProfile else { throw APIError.invalidRequest }
        let generation = identityGeneration
        isUpdatingProfile = true
        defer { isUpdatingProfile = false }
        let validate = { [self] in
            try Task.checkCancellation()
            guard identityGeneration == generation else { throw CancellationError() }
        }
        let updated = try await operation(session, validate)
        try validate()
        guard updated.user.id == session.user.id else { throw APIError.invalidResponse }
        try accept(updated)
    }

    func signOut() {
        // 即使系统 Keychain 暂时不可用，退出标记也会阻止旧令牌在下次启动恢复。
        PreferenceStore.shared.set(true, for: revokedKey)
        try? services.vault.remove(sessionKey)
        revision += 1
        identityGeneration += 1
        listeningSummary = nil
        session = nil
        details = nil
        onIdentityChange?()
    }
}

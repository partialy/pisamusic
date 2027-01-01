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
    private var didRestore = false

    private let sessionKey = "account-session-v1"

    init(demoProfile: LibraryProfile, services: PisaNetworkServices = .shared) {
        self.demoProfile = demoProfile
        self.services = services
        if !UserDefaults.standard.bool(forKey: revokedKey),
           let cached = try? services.vault.load(ServerAccountSession.self, for: sessionKey), cached.isValid {
            session = cached
            details = AccountProfileDetails(serverUser: cached.user, environment: services.environment)
        }
    }

    private var revokedKey: String { "account.signedOut.\(services.environment.rawValue)" }
    var isSignedIn: Bool { details != nil }
    var hasRealSession: Bool { session != nil }
    var avatarAsset: String { details?.avatarAsset ?? "AccountAppIcon" }
    var avatarURL: URL? { details?.avatarURL }
    var profile: LibraryProfile {
        guard let details else { return demoProfile }
        return LibraryProfile(
            name: details.nickname,
            signature: details.signature,
            listeningMinutes: hasRealSession ? 0 : demoProfile.listeningMinutes,
            level: hasRealSession ? 0 : demoProfile.level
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
        UserDefaults.standard.set(false, forKey: revokedKey)
        revision += 1
        session = result
        details = AccountProfileDetails(serverUser: result.user, environment: services.environment)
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

    func saveProfile(_ draft: AccountProfileDetails) {
        guard isSignedIn, !hasRealSession else { return }
        details = draft
    }

    func signOut() {
        // 即使系统 Keychain 暂时不可用，退出标记也会阻止旧令牌在下次启动恢复。
        UserDefaults.standard.set(true, forKey: revokedKey)
        try? services.vault.remove(sessionKey)
        revision += 1
        session = nil
        details = nil
    }
}

import Foundation

/// 三方凭据和设备绑定的 Keychain 操作在同一后台执行器串行完成。
/// KG / WY / KL 设备全局共享；QQ / 咪咕 / 5sing / 千千按 Pisa 账号隔离。
actor ThirdPartyVaultStore {
    private let vault: CredentialVault

    init(vault: CredentialVault) {
        self.vault = vault
    }

    private func sessionKey(provider: ThirdPartyProvider, accountID: String?) -> String {
        if provider.isAccountScoped {
            let scope = ThirdPartyCookiePolicy.sha256Hex(accountID ?? "")
            return "thirdparty.session.\(provider.sourceKey).\(scope.prefix(24))"
        }
        return "thirdparty.session.\(provider.sourceKey).global"
    }

    private func kgBindingKey(profile: KGProtocolProfile, userID: String) -> String {
        "thirdparty.kg-device.\(profile.sourceKey).\(userID)"
    }

    func loadSessions(accountID: String?) throws -> [ThirdPartyProvider: ThirdPartyStoredSession] {
        var sessions: [ThirdPartyProvider: ThirdPartyStoredSession] = [:]
        for provider in ThirdPartyProvider.allCases {
            try Task.checkCancellation()
            let key = sessionKey(provider: provider, accountID: accountID)
            sessions[provider] = try vault.load(ThirdPartyStoredSession.self, for: key)
        }
        return sessions
    }

    func saveSession(_ session: ThirdPartyStoredSession, accountID: String?, token: ThirdPartyWorkToken) throws {
        try token.check()
        let key = sessionKey(provider: session.provider, accountID: accountID)
        let previous = try vault.load(ThirdPartyStoredSession.self, for: key)
        try token.check()
        try vault.save(session, for: key)
        // Keychain 同步写入期间若发生取消，先恢复原记录再允许下一个写入。
        do {
            try token.check()
        } catch {
            if let previous { try vault.save(previous, for: key) }
            else { try vault.remove(key) }
            throw error
        }
    }

    func removeSession(for provider: ThirdPartyProvider, accountID: String?) throws {
        try vault.remove(sessionKey(provider: provider, accountID: accountID))
    }

    func loadKGBinding(profile: KGProtocolProfile, userID: String) throws -> KGAccountDeviceBinding? {
        try Task.checkCancellation()
        return try vault.load(KGAccountDeviceBinding.self, for: kgBindingKey(profile: profile, userID: userID))
    }

    func saveKGBinding(_ binding: KGAccountDeviceBinding, profile: KGProtocolProfile, userID: String) throws {
        try Task.checkCancellation()
        try vault.save(binding, for: kgBindingKey(profile: profile, userID: userID))
    }
}

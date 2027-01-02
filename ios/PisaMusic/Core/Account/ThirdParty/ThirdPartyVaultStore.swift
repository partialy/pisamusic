import Foundation

/// 三方账号凭据与酷狗设备绑定统一存于当前构建环境的 Keychain。
/// 隔离规则对齐 Android：KG / WY / KL 设备全局共享；QQ / 咪咕 / 5sing / 千千按 Pisa 系统账号隔离。
struct ThirdPartyVaultStore {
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

    func loadSession(for provider: ThirdPartyProvider, accountID: String?) -> ThirdPartyStoredSession? {
        try? vault.load(ThirdPartyStoredSession.self, for: sessionKey(provider: provider, accountID: accountID))
    }

    func saveSession(_ session: ThirdPartyStoredSession, accountID: String?) throws {
        try vault.save(session, for: sessionKey(provider: session.provider, accountID: accountID))
    }

    func removeSession(for provider: ThirdPartyProvider, accountID: String?) {
        try? vault.remove(sessionKey(provider: provider, accountID: accountID))
    }

    func loadKGBinding(profile: KGProtocolProfile, userID: String) -> KGAccountDeviceBinding? {
        try? vault.load(KGAccountDeviceBinding.self, for: kgBindingKey(profile: profile, userID: userID))
    }

    func saveKGBinding(_ binding: KGAccountDeviceBinding, profile: KGProtocolProfile, userID: String) throws {
        try vault.save(binding, for: kgBindingKey(profile: profile, userID: userID))
    }
}

import Observation

/// 第一版窗口级模拟会话。仅保留展示资料，不保存密码、验证码或登录凭据。
@Observable
final class AccountSessionStore {
    private let demoProfile: LibraryProfile
    private(set) var details: AccountProfileDetails?

    init(demoProfile: LibraryProfile) {
        self.demoProfile = demoProfile
    }

    var isSignedIn: Bool { details != nil }
    var avatarAsset: String { details?.avatarAsset ?? "AccountAppIcon" }
    var profile: LibraryProfile {
        guard let details else { return demoProfile }
        return LibraryProfile(
            name: details.nickname,
            signature: details.signature,
            listeningMinutes: demoProfile.listeningMinutes,
            level: demoProfile.level
        )
    }

    func signIn(displayName: String? = nil, email: String = "", phone: String = "") {
        details = AccountProfileDetails(
            nickname: displayName ?? demoProfile.name,
            signature: demoProfile.signature,
            loginName: displayName ?? "pisa_listener",
            email: email,
            phone: phone
        )
    }

    func saveProfile(_ draft: AccountProfileDetails) {
        guard isSignedIn else { return }
        details = draft
    }

    func signOut() {
        details = nil
    }
}

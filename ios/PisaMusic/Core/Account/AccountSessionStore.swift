import Observation

/// 第一版窗口级模拟会话。仅保留展示资料，不保存密码、验证码或登录凭据。
@Observable
final class AccountSessionStore {
    private let demoProfile: LibraryProfile
    private var signedInProfile: LibraryProfile?

    init(demoProfile: LibraryProfile) {
        self.demoProfile = demoProfile
    }

    var isSignedIn: Bool { signedInProfile != nil }
    var profile: LibraryProfile { signedInProfile ?? demoProfile }

    func signIn(displayName: String? = nil) {
        signedInProfile = LibraryProfile(
            name: displayName ?? demoProfile.name,
            signature: demoProfile.signature,
            listeningMinutes: demoProfile.listeningMinutes,
            level: demoProfile.level
        )
    }

    func signOut() {
        signedInProfile = nil
    }
}

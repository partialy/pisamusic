import Observation

/// 同一窗口的所有根页面共用账号信息及快捷入口的模拟未读状态。
@Observable
final class RootSidebarStore {
    let profile: LibraryProfile
    private(set) var unreadShortcuts: Set<AppRoute> = [.settings, .account]

    init(profile: LibraryProfile) {
        self.profile = profile
    }

    func markRead(_ route: AppRoute) {
        unreadShortcuts.remove(route)
    }
}

import Observation

/// 同一窗口的所有根页面共用快捷入口的模拟未读状态。
@Observable
final class RootSidebarStore {
    private(set) var unreadShortcuts: Set<AppRoute> = [.settings, .account]

    func markRead(_ route: AppRoute) {
        unreadShortcuts.remove(route)
    }
}

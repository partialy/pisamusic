import Observation

/// 同一窗口的所有根页面共用快捷入口的未读状态。
@Observable
final class RootSidebarStore {
    private(set) var unreadShortcuts: Set<AppRoute>
    private(set) var builtinItems: [String: StartupSidebarBuiltin] = [:]
    let isMock: Bool

    init(mock: Bool = true) {
        isMock = mock
        unreadShortcuts = mock ? [.settings, .account] : []
    }

    func applyStartup(_ snapshot: StartupPresentationData?) {
        var shortcuts: Set<AppRoute> = []
        let notifications = snapshot?.notifications?["unreadCount"].intValue ?? 0
        let messages = snapshot?.unreadMessages?["items"].arrayValue?.count ?? 0
        if notifications > 0 || messages > 0 { shortcuts.insert(.notifications) }
        if (snapshot?.unreadFeedbackReplies?["total"].intValue ?? 0) > 0 {
            shortcuts.insert(.sidebarFeature(.feedback))
        }
        if (snapshot?.im?["unreadCount"].intValue ?? 0) > 0 {
            shortcuts.insert(.sidebarFeature(.contactAuthor))
        }
        unreadShortcuts = shortcuts
        let items = snapshot?.sidebarMenu?["builtinItems"].arrayValue ?? []
        builtinItems = Dictionary(items.compactMap { item -> (String, StartupSidebarBuiltin)? in
            guard let key = item["key"].stringValue, let enabled = item["enabled"].boolValue else { return nil }
            return (key, .init(enabled: enabled, name: item["name"].stringValue))
        }, uniquingKeysWith: { _, last in last })
    }

    func markRead(_ route: AppRoute) {
        unreadShortcuts.remove(route)
    }
}

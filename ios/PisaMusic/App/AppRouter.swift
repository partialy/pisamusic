import Observation

enum AppTab: Hashable, Identifiable {
    case home
    case radio
    case discover
    case library
    case search

    static let primaryTabs: [Self] = [.home, .radio, .discover, .library]

    var id: Self { self }

    var title: String {
        switch self {
        case .home: "首页"
        case .radio: "FM"
        case .discover: "发现"
        case .library: "我的"
        case .search: "搜索"
        }
    }

    var symbol: String {
        switch self {
        case .home: "house"
        case .radio: "radio"
        case .discover: "safari"
        case .library: "person.crop.circle"
        case .search: "magnifyingglass"
        }
    }
}

enum HomeSection: String, CaseIterable, Identifiable {
    case recommendation = "推荐"
    case cloud = "云盘"
    case playlists = "歌单"

    var id: Self { self }
}

enum AccountCard: Hashable, Identifiable {
    case login, profile
    case feature(AccountFeature)

    var id: Self { self }
}

/// 每个窗口拥有独立导航状态，切换主入口时保留各自的返回栈。
@Observable
final class AppRouter {
    var selectedTab: AppTab = .home {
        didSet {
            if selectedTab != oldValue { closeDetailDrawer() }
            if selectedTab != .search && selectedTab != selectedPrimaryTab {
                selectedPrimaryTab = selectedTab
            }
        }
    }
    private(set) var selectedPrimaryTab: AppTab = .home
    var homeSection: HomeSection = .recommendation
    var homePath: [AppRoute] = []
    var radioPath: [AppRoute] = []
    var discoverPath: [AppRoute] = []
    var libraryPath: [AppRoute] = []
    var searchPath: [AppRoute] = []
    var accountCard: AccountCard?
    private(set) var settingsPresented = false
    var settingsPath: [AppRoute] = []
    private(set) var contactAuthorPresented = false
    private(set) var detailDrawerRoute: AppRoute?
    var detailDrawerPath: [AppRoute] = []
    private var detailDrawerEnabled = false

    private var selectedPath: [AppRoute] {
        get {
            switch selectedTab {
            case .home: homePath
            case .radio: radioPath
            case .discover: discoverPath
            case .library: libraryPath
            case .search: searchPath
            }
        }
        set {
            switch selectedTab {
            case .home: homePath = newValue
            case .radio: radioPath = newValue
            case .discover: discoverPath = newValue
            case .library: libraryPath = newValue
            case .search: searchPath = newValue
            }
        }
    }

    var activeRoute: AppRoute? { selectedPath.last }

    var hidesCompactNavigation: Bool { activeRoute != nil || selectedTab == .search }

    var hidesMiniPlayer: Bool {
        switch activeRoute {
        case .login, .account, .accountFeature: true
        default: false
        }
    }

    func closeSettings() {
        settingsPresented = false
        settingsPath.removeAll()
    }

    func closeContactAuthor() {
        contactAuthorPresented = false
    }

    func presentsDetailDrawer(_ route: AppRoute) -> Bool {
        detailDrawerEnabled && route.usesDetailDrawer && !settingsPresented
    }

    func closeDetailDrawer() {
        // 退场期间保留子栈，避免原生 pop 与面板滑出同时发生。
        detailDrawerRoute = nil
    }

    func clearClosedDetailDrawerPath() {
        if detailDrawerRoute == nil { detailDrawerPath.removeAll() }
    }

    /// 宽窄窗口切换时完整交接连续的详情栈，保留返回顺序。
    func configureDetailDrawer(enabled: Bool) {
        guard detailDrawerEnabled != enabled else { return }
        detailDrawerEnabled = enabled
        if enabled {
            let routes = Array(selectedPath.reversed().prefix(while: { $0.usesDetailDrawer }).reversed())
            guard let first = routes.first else { return }
            selectedPath.removeLast(routes.count)
            detailDrawerPath = Array(routes.dropFirst())
            detailDrawerRoute = first
        } else if let first = detailDrawerRoute {
            let routes = [first] + detailDrawerPath
            closeDetailDrawer()
            selectedPath.append(contentsOf: routes)
        }
    }

    func select(_ tab: AppTab) {
        guard selectedTab == tab else {
            selectedTab = tab
            return
        }

        switch tab {
        case .home where !homePath.isEmpty: homePath.removeAll()
        case .radio where !radioPath.isEmpty: radioPath.removeAll()
        case .discover where !discoverPath.isEmpty: discoverPath.removeAll()
        case .library where !libraryPath.isEmpty: libraryPath.removeAll()
        case .search where !searchPath.isEmpty: searchPath.removeAll()
        default: break
        }
    }

    func open(_ route: AppRoute) {
        if route == .sidebarFeature(.contactAuthor) {
            contactAuthorPresented = true
            return
        }

        if route == .settings {
            settingsPresented = true
            return
        }

        if settingsPresented {
            if settingsPath.last != route { settingsPath.append(route) }
            return
        }

        if presentsDetailDrawer(route) {
            if let root = detailDrawerRoute {
                if (detailDrawerPath.last ?? root) != route {
                    detailDrawerPath.append(route)
                }
            } else {
                detailDrawerPath.removeAll()
                detailDrawerRoute = route
            }
            return
        }

        closeDetailDrawer()
        if selectedPath.last != route { selectedPath.append(route) }
    }
}

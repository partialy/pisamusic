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

    var hidesMiniPlayer: Bool {
        let route = switch selectedTab {
        case .home: homePath.last
        case .radio: radioPath.last
        case .discover: discoverPath.last
        case .library: libraryPath.last
        case .search: searchPath.last
        }
        return switch route {
        case .settings, .login, .account, .accountFeature: true
        default: false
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
        switch selectedTab {
        case .home where homePath.last != route: homePath.append(route)
        case .radio where radioPath.last != route: radioPath.append(route)
        case .discover where discoverPath.last != route: discoverPath.append(route)
        case .library where libraryPath.last != route: libraryPath.append(route)
        case .search where searchPath.last != route: searchPath.append(route)
        default: break
        }
    }
}

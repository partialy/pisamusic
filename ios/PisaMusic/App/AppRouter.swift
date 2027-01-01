import Observation

enum AppTab: Hashable, CaseIterable, Identifiable {
    case home
    case radio
    case discover
    case library

    var id: Self { self }

    var title: String {
        switch self {
        case .home: "首页"
        case .radio: "FM"
        case .discover: "发现"
        case .library: "我的"
        }
    }

    var symbol: String {
        switch self {
        case .home: "house"
        case .radio: "radio"
        case .discover: "safari"
        case .library: "person.crop.circle"
        }
    }

    var selectedSymbol: String {
        switch self {
        case .home: "house.fill"
        case .radio: "radio.fill"
        case .discover: "safari.fill"
        case .library: "person.crop.circle.fill"
        }
    }
}

/// 每个窗口拥有独立导航状态，切换主入口时保留各自的返回栈。
@Observable
final class AppRouter {
    var selectedTab: AppTab = .home
    var homePath: [AppRoute] = []
    var radioPath: [AppRoute] = []
    var discoverPath: [AppRoute] = []
    var libraryPath: [AppRoute] = []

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
        default: break
        }
    }

    func open(_ route: AppRoute) {
        switch selectedTab {
        case .home where homePath.last != route: homePath.append(route)
        case .radio where radioPath.last != route: radioPath.append(route)
        case .discover where discoverPath.last != route: discoverPath.append(route)
        case .library where libraryPath.last != route: libraryPath.append(route)
        default: break
        }
    }
}

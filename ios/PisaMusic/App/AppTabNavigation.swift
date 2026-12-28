import SwiftUI

/// 紧凑窗口保留四个独立导航栈；宽屏保留原生 iPad 侧边栏。
struct AppTabNavigation: View {
    let catalog: any MusicCatalogRepository
    let compact: Bool

    @Environment(AppRouter.self) private var router
    @State private var mountedTabs: Set<AppTab> = [.home]

    var body: some View {
        @Bindable var router = router

        if compact {
            // 保留已访问页面的本地状态，避免隐藏系统 TabBar 引发重复的导航布局更新。
            ZStack {
                ForEach(AppTab.allCases) { tab in
                    let selected = router.selectedTab == tab
                    if selected || mountedTabs.contains(tab) {
                        AppTabRoot(catalog: catalog, tab: tab)
                            .opacity(selected ? 1 : 0)
                            .allowsHitTesting(selected)
                            .accessibilityHidden(!selected)
                            .zIndex(selected ? 1 : 0)
                    }
                }
            }
            .onChange(of: router.selectedTab, initial: true) { _, tab in
                if !mountedTabs.contains(tab) {
                    mountedTabs.insert(tab)
                }
            }
        } else {
            TabView(selection: $router.selectedTab) {
                ForEach(AppTab.allCases) { tab in
                    Tab(value: tab) {
                        AppTabRoot(catalog: catalog, tab: tab)
                    } label: {
                        Label { Text(tab.title) } icon: { PisaIcon.image(for: tab.symbol) }
                    }
                }
            }
            .tabViewStyle(.sidebarAdaptable)
            .defaultAdaptableTabBarPlacement(.sidebar)
            .tabBarMinimizeBehavior(.never)
        }
    }
}

private struct AppTabRoot: View {
    let catalog: any MusicCatalogRepository
    let tab: AppTab

    @Environment(AppRouter.self) private var router

    var body: some View {
        @Bindable var router = router

        switch tab {
        case .home:
            TabNavigationStack(path: $router.homePath, catalog: catalog) {
                HomeView(feed: catalog.home)
            }
        case .radio:
            TabNavigationStack(path: $router.radioPath, catalog: catalog) {
                RadioView()
            }
        case .discover:
            TabNavigationStack(path: $router.discoverPath, catalog: catalog) {
                DiscoverView()
            }
        case .library:
            TabNavigationStack(path: $router.libraryPath, catalog: catalog) {
                LibraryView(library: catalog.library)
            }
        }
    }
}

import SwiftUI

/// 宽窗口使用 iPad 原生顶部导航和搜索栏位，紧凑窗口使用自定义底栏。
struct AppTabNavigation: View {
    let catalog: any MusicCatalogRepository
    let compact: Bool
    let tabSearch: SearchViewModel

    @Environment(AppRouter.self) private var router
    @State private var mountedTabs: Set<AppTab> = [.home]

    var body: some View {
        @Bindable var router = router

        if compact {
            // 保留已访问页面的本地状态，避免隐藏系统 TabBar 引发重复的导航布局更新。
            ZStack {
                ForEach(AppTab.primaryTabs) { tab in
                    let selected = router.selectedTab == tab
                    if selected || mountedTabs.contains(tab) {
                        tabRoot(tab)
                            .opacity(selected ? 1 : 0)
                            .allowsHitTesting(selected)
                            .accessibilityHidden(!selected)
                            .zIndex(selected ? 1 : 0)
                    }
                }
                // 从宽窗口缩入分屏时维持当前搜索和详情栈，可用返回键退出。
                if router.selectedTab == .search {
                    tabRoot(.search)
                        .zIndex(2)
                }
            }
            .onChange(of: router.selectedTab, initial: true) { _, tab in
                if tab != .search && !mountedTabs.contains(tab) {
                    mountedTabs.insert(tab)
                }
            }
        } else {
            TabView(selection: $router.selectedTab) {
                ForEach(AppTab.primaryTabs) { tab in
                    Tab(value: tab) {
                        tabRoot(tab)
                    } label: {
                        Label { Text(tab.title) } icon: { PisaIcon.image(for: tab.symbol) }
                    }
                }
                Tab(value: AppTab.search, role: .search) {
                    tabRoot(.search)
                } label: {
                    Label { Text(AppTab.search.title) } icon: { PisaIcon.image(for: AppTab.search.symbol) }
                }
            }
            .tabViewStyle(.sidebarAdaptable)
            .defaultAdaptableTabBarPlacement(.tabBar)
            .tabBarMinimizeBehavior(.never)
        }
    }

    private func tabRoot(_ tab: AppTab) -> some View {
        AppTabRoot(catalog: catalog, tab: tab, compact: compact, tabSearch: tabSearch)
    }
}

private struct AppTabRoot: View {
    let catalog: any MusicCatalogRepository
    let tab: AppTab
    let compact: Bool
    let tabSearch: SearchViewModel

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
        case .search:
            TabNavigationStack(path: $router.searchPath, catalog: catalog) {
                if compact {
                    SearchView(tabModel: tabSearch, onBack: { router.select(router.selectedPrimaryTab) })
                } else {
                    SearchView(tabModel: tabSearch)
                }
            }
        }
    }
}

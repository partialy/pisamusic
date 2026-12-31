import SwiftUI

/// 宽窗口使用 iPad 顶部 Tab，紧凑窗口使用系统底部 Tab 与播放器附件。
struct AppTabNavigation: View {
    let catalog: any MusicCatalogRepository
    let compact: Bool
    let tabSearch: SearchViewModel

    @Environment(AppRouter.self) private var router

    private var compactSelection: Binding<AppTab> {
        Binding(get: { router.selectedPrimaryTab }, set: { router.select($0) })
    }

    var body: some View {
        @Bindable var router = router

        if compact {
            TabView(selection: compactSelection) {
                ForEach(AppTab.primaryTabs) { tab in
                    Tab(value: tab) {
                        compactTabRoot(tab)
                            .toolbarVisibility(router.hidesCompactNavigation ? .hidden : .visible, for: .tabBar)
                    } label: {
                        Label { Text(tab.title) } icon: { PisaIcon.image(for: tab.symbol) }
                    }
                }
            }
            .tabViewStyle(.tabBarOnly)
            .tabBarMinimizeBehavior(.never)
            .tabViewBottomAccessory(isEnabled: !router.hidesMiniPlayer) {
                FloatingMiniPlayerCard(usesNativeAccessory: true)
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

    private func compactTabRoot(_ tab: AppTab) -> some View {
        let showsSearch = router.selectedTab == .search && router.selectedPrimaryTab == tab
        return ZStack {
            tabRoot(tab)
                .allowsHitTesting(!showsSearch)
                .accessibilityHidden(showsSearch)
            // 宽窗口正在搜索时缩入紧凑模式，保留搜索栈与返回入口。
            if showsSearch {
                tabRoot(.search)
            }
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
        navigationContent
            .overlay(alignment: .bottom) {
                if !compact && router.selectedTab == tab && !router.hidesMiniPlayer {
                    TabletMiniPlayerDock()
                }
            }
    }

    @ViewBuilder
    private var navigationContent: some View {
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

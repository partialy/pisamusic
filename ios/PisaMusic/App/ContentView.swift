import SwiftUI
import UIKit

struct ContentView: View {
    let catalog: any MusicCatalogRepository
    @State private var router = AppRouter()
    @State private var presentation = PlayerPresentationCoordinator()
    @State private var searchHistory = SearchHistoryStore()
    #if DEBUG
    @State private var appliedPreviewTarget = false
    #endif
    @Environment(\.horizontalSizeClass) private var sizeClass

    private var usesFloatingDock: Bool {
        UIDevice.current.userInterfaceIdiom == .phone || sizeClass == .compact
    }

    private var tabBarVisibility: Visibility {
        usesFloatingDock ? .hidden : .automatic
    }

    var body: some View {
        @Bindable var router = router

        PlayerPresentationHost {
            TabView(selection: $router.selectedTab) {
                Tab(AppTab.home.title, systemImage: AppTab.home.symbol, value: AppTab.home) {
                    TabNavigationStack(path: $router.homePath, catalog: catalog, tabBarVisibility: tabBarVisibility) {
                        HomeView(feed: catalog.home)
                    }
                }

                Tab(AppTab.radio.title, systemImage: AppTab.radio.symbol, value: AppTab.radio) {
                    TabNavigationStack(path: $router.radioPath, catalog: catalog, tabBarVisibility: tabBarVisibility) {
                        RadioView()
                    }
                }

                Tab(AppTab.discover.title, systemImage: AppTab.discover.symbol, value: AppTab.discover) {
                    TabNavigationStack(path: $router.discoverPath, catalog: catalog, tabBarVisibility: tabBarVisibility) {
                        DiscoverView()
                    }
                }

                Tab(AppTab.library.title, systemImage: AppTab.library.symbol, value: AppTab.library) {
                    TabNavigationStack(path: $router.libraryPath, catalog: catalog, tabBarVisibility: tabBarVisibility) {
                        LibraryView(library: catalog.library)
                    }
                }
            }
            .tabViewStyle(.sidebarAdaptable)
            .defaultAdaptableTabBarPlacement(.sidebar)
            .tabBarMinimizeBehavior(.never)
            .safeAreaInset(edge: .bottom, spacing: 0) {
                if usesFloatingDock {
                    FloatingBottomDock(selection: Binding(get: { router.selectedTab }, set: { router.select($0) }))
                } else {
                    FloatingMiniPlayerCard()
                        .frame(maxWidth: 560)
                        .padding(.horizontal, 24)
                        .padding(.vertical, 8)
                        .frame(maxWidth: .infinity)
                }
            }
        }
        .environment(router)
        .environment(presentation)
        .environment(searchHistory)
        #if DEBUG
        .task {
            guard !appliedPreviewTarget, let target = PreviewLaunchTarget.selected else { return }
            appliedPreviewTarget = true
            switch target {
            case .library: router.select(.library)
            case .search: router.open(.search())
            case .searchResults: router.open(.search(initialQuery: "晨间"))
            case .player: presentation.present()
            case .radio: router.select(.radio)
            case .discover: router.select(.discover)
            }
        }
        #endif
    }
}

#if DEBUG
#Preview("主界面 · 竖屏", traits: .portrait) {
    ContentView(catalog: MockMusicCatalog())
        .environment(PlaybackStore.mock())
}

#Preview("主界面 · 横屏", traits: .landscapeLeft) {
    ContentView(catalog: MockMusicCatalog())
        .environment(PlaybackStore.mock())
}

#Preview("首页内容 · 轻量") {
    @Previewable @State var router = AppRouter()
    let catalog = MockMusicCatalog()

    TabNavigationStack(path: Binding(get: { router.homePath }, set: { router.homePath = $0 }), catalog: catalog) {
        HomeView(feed: catalog.home)
    }
    .environment(router)
    .environment(PlaybackStore.mock())
    .environment(PlayerPresentationCoordinator())
    .environment(SearchHistoryStore())
}

#Preview("搜索") {
    @Previewable @State var path: [AppRoute] = []
    let catalog = MockMusicCatalog()

    TabNavigationStack(path: $path, catalog: catalog) {
        SearchView(catalog: catalog)
    }
    .environment(PlaybackStore.mock())
    .environment(SearchHistoryStore())
}

#Preview("搜索结果") {
    @Previewable @State var path: [AppRoute] = []
    let catalog = MockMusicCatalog()

    TabNavigationStack(path: $path, catalog: catalog) {
        SearchView(catalog: catalog, initialQuery: "晨间")
    }
    .environment(PlaybackStore.mock())
    .environment(SearchHistoryStore())
}
#endif

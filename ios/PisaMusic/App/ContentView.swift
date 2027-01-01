import SwiftUI
import UIKit

struct ContentView: View {
    let catalog: any MusicCatalogRepository
    @State private var router = AppRouter()
    @State private var presentation = PlayerPresentationCoordinator()
    @State private var searchHistory = SearchHistoryStore()
    @AppStorage(PhoneLayoutPreview.storageKey) private var phonePreviewEnabled = false
    #if DEBUG
    @State private var appliedPreviewTarget = false
    #endif
    @Environment(\.horizontalSizeClass) private var sizeClass

    private var isPhonePreviewActive: Bool {
        UIDevice.current.userInterfaceIdiom == .pad && phonePreviewEnabled
    }

    private var usesCompactDockLayout: Bool {
        isPhonePreviewActive || UIDevice.current.userInterfaceIdiom == .phone || sizeClass == .compact
    }

    var body: some View {
        PhoneLayoutPreviewHost(enabled: isPhonePreviewActive, onExit: {
            phonePreviewEnabled = false
        }) {
            PlayerPresentationHost {
                AppTabNavigation(catalog: catalog, compact: usesCompactDockLayout)
                    .overlay(alignment: .bottom) {
                        if usesCompactDockLayout {
                            FloatingBottomNavigation()
                        } else {
                            FloatingMiniPlayerCard()
                                .frame(maxWidth: 520)
                                .padding(.horizontal, 24)
                                .padding(.bottom, 12)
                                .frame(maxWidth: .infinity)
                        }
                    }
            }
        }
        .environment(\.dockScrollMargin, usesCompactDockLayout ? 140 : 76)
        .environment(router)
        .environment(presentation)
        .environment(searchHistory)
        .onChange(of: isPhonePreviewActive) { _, _ in
            presentation.dismiss(reduceMotion: true)
            presentation.anchorGeometry = nil
            presentation.targetGeometry = nil
        }
        #if DEBUG
        .task {
            guard !appliedPreviewTarget else { return }
            appliedPreviewTarget = true
            if UIDevice.current.userInterfaceIdiom == .pad,
               ProcessInfo.processInfo.arguments.contains("--preview-phone-layout") {
                phonePreviewEnabled = true
            }
            guard let target = PreviewLaunchTarget.selected else { return }
            switch target {
            case .library: router.select(.library)
            case .search: router.open(.search())
            case .searchResults: router.open(.search(initialQuery: "晨间"))
            case .player: presentation.present()
            case .radio: router.select(.radio)
            case .discover: router.select(.discover)
            case .settings: router.open(.settings)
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

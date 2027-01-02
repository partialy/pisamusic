import SwiftUI

/// 原生导航页和通用抽屉统一通过同一个路由分发业务页面。
struct AppRouteDestination: View {
    let route: AppRoute
    let catalog: any MusicCatalogRepository
    var onClose: (() -> Void)? = nil

    @Environment(\.homeCatalog) private var homeCatalog
    @Environment(\.cloudMusicStore) private var cloudMusic
    @Environment(\.searchRepository) private var searchRepository
    @Environment(DownloadManager.self) private var downloadManager: DownloadManager?

    var body: some View {
        switch route {
        case .search(let initialQuery):
            SearchView(catalog: catalog, repository: searchRepository, initialQuery: initialQuery)
        case .settings:
            SettingsView(library: catalog.library)
        case .dailyRecommendation:
            if let homeCatalog {
                HomeRemoteCollectionView(summary: HomeRemoteCollectionView.dailySummary, home: homeCatalog, onClose: onClose)
            } else {
                MusicCollectionDestination(route: route, catalog: catalog, onClose: onClose)
            }
        case .collection(let summary):
            if summary.syncItemType == "favorite_playlist",
               let searchRepository,
               let normalized = AccountLibraryStore.normalizedPlaylistSyncKey(for: summary),
               let platform = MusicSource(rawValue: normalized.source),
               platform != .local, platform != .cloud {
                let loadRef = SearchCollectionKey(source: platform, id: normalized.id, artist: false).reference
                SearchCollectionView(summary: summary, repository: searchRepository, onClose: onClose, loadReference: loadRef)
                    .id(loadRef)
            } else if let searchRepository, SearchCollectionKey(summary.reference) != nil {
                SearchCollectionView(summary: summary, repository: searchRepository, onClose: onClose)
                    .id(summary.reference)
            } else if let homeCatalog, HomeRemoteCollectionView.supports(summary.reference) {
                HomeRemoteCollectionView(summary: summary, home: homeCatalog, onClose: onClose)
            } else {
                MusicCollectionDestination(route: route, catalog: catalog, onClose: onClose)
            }
        case .downloads:
            if downloadManager != nil {
                DownloadsView(onClose: onClose)
            } else {
                MusicCollectionDestination(route: route, catalog: catalog, onClose: onClose)
            }
        case .favorites, .thirdPartyFavorites, .history:
            MusicCollectionDestination(route: route, catalog: catalog, onClose: onClose)
        case .localMusic, .cloud:
            LocalMusicView(initialTab: route == .cloud ? .cloud : .local, importCandidates: catalog.home.tracks, onClose: onClose)
        case .localMusicGroup(let key):
            LocalMusicGroupView(key: key, onClose: onClose)
        case .playlistSquare, .radarPlaylist:
            if let homeCatalog {
                HomePublicPlaylistDirectory(title: route.title, home: homeCatalog, onClose: onClose)
            } else if route == .radarPlaylist {
                MusicCollectionDestination(route: route, catalog: catalog, onClose: onClose)
            } else {
                PlaylistDirectoryView(title: route.title, collections: catalog.home.playlists, onClose: onClose)
            }
        case .musicSpace, .cloudMusicBrowse:
            if let cloudMusic {
                CloudMusicBrowser(repository: cloudMusic.repository, onClose: onClose)
            } else {
                MusicCollectionView(detail: catalog.library.cloud, onClose: onClose)
            }
        case .cloudMusicSubmit:
            if let cloudMusic {
                CloudMusicSubmissionView(store: cloudMusic, onClose: onClose)
            } else {
                FeaturePlaceholderView(route: route, onClose: onClose)
            }
        case .cloudMusicHistory:
            if let cloudMusic {
                CloudMusicHistoryView(store: cloudMusic, onClose: onClose)
            } else {
                FeaturePlaceholderView(route: route, onClose: onClose)
            }
        case .playlists:
            LibraryPlaylistDirectory(catalogPlaylists: catalog.library.playlists, onClose: onClose)
        case .account:
            AccountProfileView(library: catalog.library, isCard: false)
                .toolbarVisibility(.hidden, for: .navigationBar)
                .toolbarVisibility(.hidden, for: .tabBar)
        case .login:
            AccountAuthView()
                .toolbarVisibility(.hidden, for: .navigationBar)
                .toolbarVisibility(.hidden, for: .tabBar)
        case .accountFeature(let feature):
            AccountFeatureView(feature: feature, library: catalog.library, isCard: false)
                .toolbarVisibility(.hidden, for: .navigationBar)
                .toolbarVisibility(.hidden, for: .tabBar)
        default:
            FeaturePlaceholderView(route: route, onClose: onClose)
        }
    }
}

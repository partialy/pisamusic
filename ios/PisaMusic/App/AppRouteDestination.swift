import SwiftUI

/// 原生导航页和通用抽屉统一通过同一个路由分发业务页面。
struct AppRouteDestination: View {
    let route: AppRoute
    let catalog: any MusicCatalogRepository
    var onClose: (() -> Void)? = nil

    @Environment(AccountLibraryStore.self) private var accountLibrary
    @Environment(CollectionFavoritesStore.self) private var collectionFavorites
    @Environment(LibraryPlaylistStore.self) private var libraryPlaylists

    var body: some View {
        switch route {
        case .search(let initialQuery):
            SearchView(catalog: catalog, initialQuery: initialQuery)
        case .settings:
            SettingsView(library: catalog.library)
        case .collection, .dailyRecommendation, .radarPlaylist, .favorites, .thirdPartyFavorites, .downloads, .history:
            MusicCollectionDestination(route: route, catalog: catalog, onClose: onClose)
        case .localMusic, .cloud:
            LocalMusicView(initialTab: route == .cloud ? .cloud : .local, importCandidates: catalog.home.tracks, onClose: onClose)
        case .localMusicGroup(let key):
            LocalMusicGroupView(key: key, onClose: onClose)
        case .playlistSquare, .musicSpace:
            PlaylistDirectoryView(title: route.title, collections: catalog.home.playlists, onClose: onClose)
        case .playlists:
            PlaylistDirectoryView(
                title: route.title,
                collections: accountLibrary.isActive ? accountLibrary.owned + accountLibrary.collected : collectionFavorites.merged(with: libraryPlaylists.collections(in: catalog.library.playlists)),
                onClose: onClose
            )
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

import SwiftUI

struct TabNavigationStack<Content: View>: View {
    @Environment(CollectionFavoritesStore.self) private var collectionFavorites
    @Environment(LibraryPlaylistStore.self) private var libraryPlaylists
    @State private var rootViewportSize: CGSize = .zero
    @Binding var path: [AppRoute]
    let catalog: any MusicCatalogRepository
    @ViewBuilder var content: () -> Content

    var body: some View {
        NavigationStack(path: $path) {
            content()
                .onGeometryChange(for: CGSize.self) { $0.size } action: { size in
                    rootViewportSize = size
                }
                .environment(\.rootSidebarViewportSize, rootViewportSize)
                .navigationDestination(for: AppRoute.self) { route in
                    destination(route)
                }
        }
    }

    @ViewBuilder
    private func destination(_ route: AppRoute) -> some View {
        switch route {
        case .search(let initialQuery): SearchView(catalog: catalog, initialQuery: initialQuery)
        case .settings: SettingsView(library: catalog.library)
        case .collection, .dailyRecommendation, .radarPlaylist, .favorites, .thirdPartyFavorites, .cloud, .localMusic, .downloads, .history:
            MusicCollectionDestination(route: route, catalog: catalog)
        case .playlistSquare: PlaylistDirectoryView(title: route.title, collections: catalog.home.playlists)
        case .playlists: PlaylistDirectoryView(title: route.title, collections: collectionFavorites.merged(with: libraryPlaylists.collections(in: catalog.library.playlists)))
        case .musicSpace: PlaylistDirectoryView(title: route.title, collections: catalog.home.playlists)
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
        default: FeaturePlaceholderView(route: route)
        }
    }

}

import SwiftUI

struct LibraryView: View {
    let library: LibraryCatalog
    @Environment(CollectionFavoritesStore.self) private var collectionFavorites
    @Environment(LibraryPlaylistStore.self) private var localPlaylists
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var viewportSize: CGSize = .zero
    @State private var playlistTab: LibraryPlaylistTab = .local

    private let topAnchor = "library.top"
    private let playlistAnchor = "library.playlists"

    private var layout: LibraryDashboardLayout {
        LibraryDashboardLayout(
            viewportWidth: viewportSize.width,
            isRegularWidth: sizeClass == .regular,
            isAccessibilitySize: dynamicTypeSize.isAccessibilitySize
        )
    }

    private var totalPlaylistCount: Int {
        collectionFavorites.merged(with: localPlaylists.collections(in: library.playlists)).count
    }

    private var localMusicCount: Int {
        Set((library.local.tracks + library.downloads.tracks).map(\.id)).count
    }

    var body: some View {
        ScrollViewReader { reader in
            dashboard(reader: reader)
                .navigationBarTitleDisplayMode(.inline)
                .toolbarBackground(.hidden, for: .navigationBar)
                .toolbar {
                    RootTitleToolbarItem(tab: .library) {
                        withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.25)) {
                            reader.scrollTo(topAnchor, anchor: .top)
                        }
                    }
                    RootToolbar(libraryProfile: library.profile, menuViewportSize: viewportSize)
                }
        }
    }

    private func dashboard(reader: ScrollViewProxy) -> some View {
        DashboardScroll(spacing: layout.isWide ? 24 : 20, horizontalPadding: layout.horizontalPadding) {
            LibraryProfileCard(
                profile: library.profile,
                favoriteCount: library.favorites.tracks.count,
                playlistCount: totalPlaylistCount,
                localCount: localMusicCount,
                layout: layout
            )
            .id(topAnchor)

            LibraryShortcutCards(
                library: library,
                favoritePlaylistCount: collectionFavorites.favorites.count,
                layout: layout
            ) {
                withAnimation(reduceMotion ? nil : .snappy(duration: 0.25)) {
                    playlistTab = .favorites
                    reader.scrollTo(playlistAnchor, anchor: .top)
                }
            }

            LibraryPlaylistSection(
                catalogPlaylists: library.playlists,
                layout: layout,
                tab: $playlistTab
            )
            .id(playlistAnchor)

            VStack(alignment: .leading, spacing: 10) {
                DashboardSectionHeader(title: "最近播放", tone: .violet, destination: .history)
                ForEach(Array(library.history.tracks.prefix(3))) { track in
                    TrackRow(track: track, queue: library.history.tracks, queueTitle: "最近播放")
                }
            }

            VStack(alignment: .leading, spacing: 10) {
                DashboardSectionHeader(title: "更多")
                FeatureGrid(routes: [.cloud, .history, .notifications, .settings, .faq])
            }
        }
        .onGeometryChange(for: CGSize.self) { $0.size } action: { size in
            viewportSize = size
        }
    }
}

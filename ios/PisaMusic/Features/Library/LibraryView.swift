import SwiftUI

struct LibraryView: View {
    let library: LibraryCatalog
    @Environment(AccountLibraryStore.self) private var accountLibrary
    @Environment(CollectionFavoritesStore.self) private var collectionFavorites
    @Environment(LibraryPlaylistStore.self) private var localPlaylists
    @Environment(LocalMusicStore.self) private var localMusic
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var viewportWidth: CGFloat = 0
    @State private var playlistTab: LibraryPlaylistTab = .local

    private let topAnchor = "library.top"
    private let playlistAnchor = "library.playlists"

    private var layout: LibraryDashboardLayout {
        LibraryDashboardLayout(
            viewportWidth: viewportWidth,
            isRegularWidth: sizeClass == .regular,
            isAccessibilitySize: dynamicTypeSize.isAccessibilitySize
        )
    }

    private var totalPlaylistCount: Int? {
        if accountLibrary.isActive { return accountLibrary.current.map { $0.owned.count + $0.collected.count } }
        return collectionFavorites.merged(with: localPlaylists.collections(in: library.playlists)).count
    }

    private var localMusicCount: Int? {
        accountLibrary.isActive ? nil : localMusic.tracks.count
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
                    RootToolbar()
                }
        }
    }

    private func dashboard(reader: ScrollViewProxy) -> some View {
        DashboardScroll(spacing: layout.isWide ? 24 : 20, horizontalPadding: layout.horizontalPadding) {
            LibraryProfileCard(
                favoriteCount: accountLibrary.isActive ? accountLibrary.current?.favorites.tracks.count : library.favorites.tracks.count,
                playlistCount: totalPlaylistCount,
                localCount: localMusicCount,
                layout: layout
            )
            .id(topAnchor)

            if accountLibrary.isActive && accountLibrary.isLoading && accountLibrary.current == nil {
                ProgressView("正在同步音乐资料").frame(maxWidth: .infinity)
            }
            if accountLibrary.isActive, let error = accountLibrary.error {
                HStack {
                    PisaMessageText(message: .init(error, tone: .error))
                    Spacer()
                    Button("重试") { Task { await accountLibrary.refresh() } }
                }
            }
            LibraryShortcutCards(
                library: library,
                favoritePlaylistCount: accountLibrary.isActive ? accountLibrary.current?.collected.count : collectionFavorites.favorites.count,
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
                let history = accountLibrary.isActive ? accountLibrary.recent.tracks : library.history.tracks
                if history.isEmpty { Text("暂无播放记录").font(.subheadline).foregroundStyle(PisaTheme.secondary) }
                ForEach(Array(history.prefix(3))) { track in
                    TrackRow(track: track, queue: history, queueTitle: "最近播放")
                }
            }

            VStack(alignment: .leading, spacing: 10) {
                DashboardSectionHeader(title: "更多")
                FeatureGrid(routes: [.cloud, .history, .notifications, .settings, .faq])
            }
        }
        .task { if accountLibrary.isActive { await accountLibrary.refresh() } }
        .refreshable { if accountLibrary.isActive { await accountLibrary.refresh(force: true) } }
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width in
            viewportWidth = width
        }
    }
}

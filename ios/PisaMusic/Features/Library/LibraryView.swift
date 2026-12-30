import SwiftUI

struct LibraryView: View {
    let library: LibraryCatalog
    @Environment(CollectionFavoritesStore.self) private var collectionFavorites
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private let topAnchor = "library.top"

    private var playlists: [MusicCollectionSummary] { collectionFavorites.merged(with: library.playlists) }

    var body: some View {
        ScrollViewReader { reader in
            dashboard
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

    private var dashboard: some View {
        DashboardScroll {
            LibraryProfileCard(profile: library.profile, favoriteCount: library.favorites.tracks.count, playlistCount: playlists.count)
                .id(topAnchor)

            VStack(alignment: .leading, spacing: 9) {
                FeatureCard(route: .favorites, subtitle: "\(library.favorites.tracks.count) 首 · 我的红心收藏", tone: .rose, prominent: true)
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 162), spacing: 9)], spacing: 9) {
                    FeatureCard(route: .playlists, subtitle: "\(playlists.count) 个歌单", tone: .amber)
                    FeatureCard(route: .localMusic, subtitle: "\(library.local.tracks.count) 首", tone: .sky)
                    FeatureCard(route: .downloads, subtitle: "\(library.downloads.tracks.count) 首", tone: .emerald)
                    FeatureCard(route: .cloud, subtitle: "\(library.cloud.tracks.count) 首", tone: .sky)
                }
            }

            VStack(alignment: .leading, spacing: 10) {
                DashboardSectionHeader(title: "我的歌单", tone: .amber, destination: .playlists)
                CollectionGrid(collections: [library.favorites.summary] + playlists)
            }

            VStack(alignment: .leading, spacing: 10) {
                DashboardSectionHeader(title: "最近播放", tone: .violet, destination: .history)
                ForEach(Array(library.history.tracks.prefix(3))) { track in
                    TrackRow(track: track, queue: library.history.tracks, queueTitle: "最近播放")
                }
            }

            VStack(alignment: .leading, spacing: 10) {
                DashboardSectionHeader(title: "更多")
                FeatureGrid(routes: [.history, .notifications, .settings, .faq])
            }
        }
    }
}

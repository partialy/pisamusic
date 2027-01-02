import SwiftUI

struct HomeRecommendationSections: View {
    let feed: HomeRecommendationFeed
    let viewportSize: CGSize
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.homeCatalog) private var homeCatalog

    var body: some View {
        let layout = HomeRecommendationLayout(
            viewportSize: viewportSize,
            isRegularWidth: sizeClass == .regular,
            isAccessibilitySize: dynamicTypeSize.isAccessibilitySize
        )

        VStack(alignment: .leading, spacing: 20) {
            if let homeCatalog {
                if let playlists = homeCatalog.playlists.value {
                    HomePlaylistStrip(playlists: playlists, layout: layout)
                } else {
                    HomeCatalogFeedback(title: "推荐歌单", failed: homeCatalog.playlists.failed) {
                        await homeCatalog.loadPlaylists(force: true)
                    }
                }
                if let tracks = homeCatalog.songs.value {
                    HomeSongStrip(tracks: tracks, layout: layout)
                } else {
                    HomeCatalogFeedback(title: "今日歌曲推荐", failed: homeCatalog.songs.failed) {
                        await homeCatalog.loadSongs(force: true)
                    }
                }
            } else {
                HomePlaylistStrip(playlists: feed.playlists, layout: layout)
                HomeSongStrip(tracks: feed.tracks, layout: layout)
            }
        }
    }
}

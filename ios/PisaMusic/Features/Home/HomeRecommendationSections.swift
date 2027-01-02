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

        LazyVStack(alignment: .leading, spacing: 20) {
            if let homeCatalog {
                if let playlists = homeCatalog.playlists.value {
                    HomePlaylistStrip(playlists: playlists, layout: layout)
                } else {
                    CatalogLoadFeedback(title: "推荐歌单", failed: homeCatalog.playlists.failed) {
                        await homeCatalog.loadPlaylists(force: true)
                    }
                }
                if let tracks = homeCatalog.songs.value {
                    HomeSongStrip(tracks: tracks, layout: layout)
                } else {
                    CatalogLoadFeedback(title: "今日歌曲推荐", failed: homeCatalog.songs.failed) {
                        await homeCatalog.loadSongs(force: true)
                    }
                }
                HomeTopCardSectionsView(homeCatalog: homeCatalog, layout: layout)
            } else {
                HomePlaylistStrip(playlists: feed.playlists, layout: layout)
                HomeSongStrip(tracks: feed.tracks, layout: layout)
            }
        }
    }
}

/// 单独订阅 `topCards`，避免 4 个推荐区块渐进加载连带重绘上方推荐歌单和今日歌曲。
private struct HomeTopCardSectionsView: View {
    let homeCatalog: HomeCatalogStore
    let layout: HomeRecommendationLayout

    var body: some View {
        ForEach(homeCatalog.topCards) { section in
            if section.isLoading && section.tracks.isEmpty {
                VStack(alignment: .leading, spacing: 10) {
                    DashboardSectionHeader(title: "正在加载推荐…", tone: topCardTone(section.cardID))
                    ProgressView()
                        .frame(maxWidth: .infinity, minHeight: 80)
                }
            } else if !section.tracks.isEmpty && !section.title.isEmpty {
                HomeSongStrip(
                    tracks: section.tracks,
                    layout: layout,
                    title: section.title,
                    tone: topCardTone(section.cardID),
                    accessibilityID: "home.topCard.\(section.cardID)"
                )
            }
        }
    }

    private func topCardTone(_ cardID: Int) -> FeatureTone {
        switch cardID {
        case 3: .sky
        case 4: .violet
        case 5: .emerald
        default: .amber
        }
    }
}

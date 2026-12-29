import SwiftUI

struct HomeRecommendationSections: View {
    let feed: HomeRecommendationFeed
    let viewportSize: CGSize
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        let layout = HomeRecommendationLayout(
            viewportSize: viewportSize,
            isRegularWidth: sizeClass == .regular,
            isAccessibilitySize: dynamicTypeSize.isAccessibilitySize
        )

        VStack(alignment: .leading, spacing: 20) {
            HomePlaylistStrip(playlists: feed.playlists, layout: layout)
            HomeSongStrip(tracks: feed.tracks, layout: layout)
        }
    }
}

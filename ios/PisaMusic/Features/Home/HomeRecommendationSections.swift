import SwiftUI

struct HomeRecommendationSections: View {
    let feed: HomeRecommendationFeed

    var body: some View {
        VStack(alignment: .leading, spacing: 20) {
            VStack(alignment: .leading, spacing: 10) {
                DashboardSectionHeader(title: "今日推荐歌单", tone: .violet, destination: .playlistSquare)
                if feed.playlists.isEmpty {
                    DashboardEmptyState(symbol: "music.note.list", message: "暂无推荐歌单", artwork: "DefaultPlaylistCover")
                } else {
                    ScrollView(.horizontal) {
                        LazyHStack(alignment: .top, spacing: 10) {
                            ForEach(feed.playlists) { playlist in
                                CollectionTile(collection: playlist)
                                    .frame(width: 114)
                            }
                        }
                    }
                    .scrollIndicators(.hidden)
                }
            }

            VStack(alignment: .leading, spacing: 10) {
                DashboardSectionHeader(title: "今日歌曲推荐", tone: .rose, destination: .dailyRecommendation)
                if feed.tracks.isEmpty {
                    DashboardEmptyState(symbol: "music.note", message: "暂无推荐歌曲", artwork: "DefaultTrackCover")
                } else {
                    ForEach(feed.tracks) { track in
                        TrackRow(track: track, queue: feed.tracks)
                    }
                }
            }
        }
    }
}

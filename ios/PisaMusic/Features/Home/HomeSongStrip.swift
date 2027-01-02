import SwiftUI

struct HomeSongStrip: View {
    let tracks: [TrackSummary]
    let layout: HomeRecommendationLayout
    var title: String = "今日歌曲推荐"
    var tone: FeatureTone = .rose
    var accessibilityID: String = "home.recommendedSongs"
    @Environment(PlaybackStore.self) private var playback
    @ScaledMetric(relativeTo: .body) private var rowHeight: CGFloat = 68

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                DashboardSectionHeader(title: title, tone: tone)
                Button {
                    if let first = tracks.first {
                        playback.play(first, queue: tracks, queueTitle: title)
                    }
                } label: {
                    Label { Text("播放全部") } icon: { PisaIcon("play.circle", size: 15) }
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(PisaTheme.brand)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 7)
                        .background(PisaTheme.brand.opacity(0.10), in: Capsule())
                }
                .buttonStyle(.plain)
                .disabled(tracks.isEmpty)
            }
            if tracks.isEmpty {
                DashboardEmptyState(symbol: "music.note", message: "暂无推荐歌曲", artwork: "DefaultTrackCover")
            } else {
                ScrollView(.horizontal) {
                    LazyHGrid(rows: rows, alignment: .top, spacing: 12) {
                        ForEach(tracks) { track in
                            TrackRow(track: track, queue: tracks, showsFavorite: true, showsAlbum: false, queueTitle: title)
                                .frame(width: layout.songWidth, height: rowHeight, alignment: .center)
                        }
                    }
                }
                .scrollIndicators(.hidden)
                .accessibilityIdentifier(accessibilityID)
            }
        }
    }

    private var rows: [GridItem] {
        Array(repeating: GridItem(.fixed(rowHeight), spacing: 2), count: min(tracks.count, layout.songRows))
    }
}

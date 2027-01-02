import SwiftUI

struct HomePlaylistStrip: View {
    let playlists: [MusicCollectionSummary]
    let layout: HomeRecommendationLayout
    @ScaledMetric(relativeTo: .caption) private var titleHeight: CGFloat = 40

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            DashboardSectionHeader(title: "今日推荐歌单", tone: .violet, destination: .playlistSquare)
            if playlists.isEmpty {
                DashboardEmptyState(symbol: "music.note.list", message: "暂无推荐歌单", artwork: "DefaultPlaylistCover")
            } else {
                ScrollView(.horizontal) {
                    LazyHGrid(rows: rows, alignment: .top, spacing: 10) {
                        ForEach(playlists) { playlist in
                            HomePlaylistTile(playlist: playlist, width: layout.playlistWidth)
                        }
                    }
                }
                .scrollIndicators(.hidden)
                .accessibilityIdentifier("home.recommendedPlaylists")
            }
        }
    }

    private var rows: [GridItem] {
        Array(
            repeating: GridItem(.fixed(layout.playlistWidth + titleHeight), spacing: 10, alignment: .top),
            count: min(layout.playlistRows, playlists.count)
        )
    }
}

private struct HomePlaylistTile: View {
    let playlist: MusicCollectionSummary
    let width: CGFloat

    private var countLabel: String {
        guard let playCount = playlist.playCount else { return "\(playlist.trackCount) 首" }
        if playCount < 10_000 { return "\(playCount)" }
        return (Double(playCount) / 10_000).formatted(.number.precision(.fractionLength(1))) + "万"
    }

    var body: some View {
        AppRouteLink(route: AppRoute.collection(playlist)) {
            VStack(alignment: .leading, spacing: 6) {
                MusicArtworkView(
                    asset: playlist.artwork, cornerRadius: 12,
                    remoteURL: playlist.remoteArtworkURL, reference: playlist.artworkReference)
                    .frame(width: width, height: width)
                    .overlay(alignment: .bottom) {
                        HStack(spacing: 4) {
                            Text(countLabel)
                                .font(.caption2.weight(.semibold))
                                .lineLimit(1)
                            Spacer(minLength: 0)
                            PisaIcon("play.circle", size: 20)
                        }
                        .foregroundStyle(.white)
                        .padding(6)
                        .background {
                            LinearGradient(colors: [.clear, .black.opacity(0.55)], startPoint: .top, endPoint: .bottom)
                        }
                        .accessibilityHidden(true)
                    }
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                Text(playlist.title)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(PisaTheme.text)
                    .lineLimit(2, reservesSpace: true)
            }
            .frame(width: width, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(playlist.title)
        .accessibilityValue(playlist.playCount == nil ? countLabel : "播放 \(countLabel) 次")
    }
}

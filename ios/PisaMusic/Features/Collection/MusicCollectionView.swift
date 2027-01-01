import SwiftUI

struct MusicCollectionView: View {
    let detail: MusicCollectionDetail
    @Environment(PlaybackStore.self) private var playback

    var body: some View {
        DashboardScroll {
            HStack(spacing: 16) {
                MusicArtworkView(asset: detail.summary.artwork, cornerRadius: 16)
                    .frame(width: 112, height: 112)
                VStack(alignment: .leading, spacing: 8) {
                    Text(detail.summary.title)
                        .font(.title2.weight(.bold))
                    Text(detail.summary.subtitle)
                        .font(.subheadline)
                        .foregroundStyle(PisaTheme.secondary)
                    Text("\(detail.tracks.count) 首歌曲")
                        .font(.caption)
                        .foregroundStyle(PisaTheme.secondary)
                }
                Spacer(minLength: 0)
            }
            Button {
                if let first = detail.tracks.first {
                    playback.play(first, queue: detail.tracks)
                }
            } label: {
                Label { Text("播放全部") } icon: { PisaIcon("play.fill", size: 22) }
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.glassProminent)
            .tint(PisaTheme.brand)
            .disabled(detail.tracks.isEmpty)

            LazyVStack(spacing: 8) {
                ForEach(detail.tracks) { track in
                    TrackRow(track: track, queue: detail.tracks)
                }
            }
        }
        .navigationTitle(detail.summary.title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(.hidden, for: .navigationBar)
    }
}

struct PlaylistDirectoryView: View {
    let title: String
    let collections: [MusicCollectionSummary]

    var body: some View {
        DashboardScroll {
            CollectionGrid(collections: collections)
        }
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(.hidden, for: .navigationBar)
    }
}

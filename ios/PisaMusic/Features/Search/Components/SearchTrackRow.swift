import SwiftUI

struct SearchTrackRow: View {
    let track: TrackSummary
    let queue: [TrackSummary]
    @Environment(PlaybackStore.self) private var playback

    private var isCurrent: Bool { playback.currentTrack?.id == track.id }
    private var isFavorite: Bool { playback.isFavorite(track) }

    var body: some View {
        HStack(spacing: 3) {
            Button {
                playback.play(track, queue: queue)
            } label: {
                HStack(spacing: 10) {
                    MusicArtworkView(asset: track.artwork, cornerRadius: 7)
                        .frame(width: 40, height: 40)
                        .overlay {
                            if isCurrent {
                                RoundedRectangle(cornerRadius: 7)
                                    .fill(.black.opacity(0.38))
                                PisaIcon(playback.isPlaying ? "waveform" : "pause.fill", size: 21)
                                    .foregroundStyle(.white)
                            }
                        }

                    VStack(alignment: .leading, spacing: 3) {
                        Text(track.title)
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(isCurrent ? PisaTheme.brand : PisaTheme.text)
                            .lineLimit(1)
                        HStack(spacing: 5) {
                            if let source = track.sourceTag {
                                SearchSourceBadge(text: source)
                            }
                            Text(track.artist)
                                .font(.caption)
                                .foregroundStyle(PisaTheme.secondary)
                                .lineLimit(1)
                        }
                    }
                    Spacer(minLength: 0)
                }
                .frame(maxWidth: .infinity, minHeight: 56, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            Button {
                playback.toggleFavorite(track)
            } label: {
                PisaIcon(isFavorite ? "heart.fill" : "heart", size: 23)
                    .foregroundStyle(isFavorite ? FeatureTone.rose.accent : PisaTheme.secondary)
                    .frame(width: 36, height: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(isFavorite ? "取消收藏" : "收藏")

            TrackRowMenu(track: track, queue: queue, symbol: "ellipsis.vertical")
        }
    }
}

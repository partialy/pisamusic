import SwiftUI

struct TrackRow: View {
    let track: TrackSummary
    let queue: [TrackSummary]
    var showsFavorite = false
    var showsAlbum = true
    var queueTitle: String? = nil
    @Environment(PlaybackStore.self) private var playback

    var body: some View {
        HStack(spacing: 8) {
            Button {
                playback.play(track, queue: queue, queueTitle: queueTitle)
            } label: {
                HStack(spacing: 11) {
                    MusicArtworkView(asset: track.artwork, cornerRadius: 12)
                        .frame(width: 46, height: 46)
                    VStack(alignment: .leading, spacing: 4) {
                        Text(track.title)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(playback.currentTrack?.id == track.id ? PisaTheme.brand : PisaTheme.text)
                            .lineLimit(1)
                        Text(showsAlbum ? "\(track.artist) · \(track.album)" : track.artist)
                            .font(.caption)
                            .foregroundStyle(PisaTheme.secondary)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 0)
                    if playback.currentTrack?.id == track.id {
                        PisaIcon(playback.isPlaying ? "waveform" : "pause.circle", size: 17)
                            .foregroundStyle(PisaTheme.brand)
                    }
                }
                .frame(minHeight: 48)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if showsFavorite {
                TrackFavoriteButton(track: track)
            }
            TrackRowMenu(track: track, queue: queue, queueTitle: queueTitle)
        }
        .padding(.vertical, 3)
    }
}

struct TrackFavoriteButton: View {
    let track: TrackSummary
    @Environment(PlaybackStore.self) private var playback

    private var isFavorite: Bool { playback.isFavorite(track) }

    var body: some View {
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
    }
}

struct TrackRowMenu: View {
    let track: TrackSummary
    let queue: [TrackSummary]
    var symbol = "ellipsis"
    var queueTitle: String? = nil
    @Environment(PlaybackStore.self) private var playback

    var body: some View {
        Menu {
            Button { playback.play(track, queue: queue, queueTitle: queueTitle) } label: {
                Label { Text("播放") } icon: { PisaIcon.image(for: "play.fill") }
            }
            Button { playback.enqueueNext(track) } label: {
                Label { Text("下一首播放") } icon: { PisaIcon.image(for: "text.line.first.and.arrowtriangle.forward") }
            }
        } label: {
            PisaIcon(symbol, size: 24)
                .foregroundStyle(PisaTheme.secondary)
                .frame(width: 32, height: 44)
                .contentShape(Rectangle())
                .accessibilityLabel("更多操作")
        }
    }
}

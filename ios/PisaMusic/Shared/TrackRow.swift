import SwiftUI

struct TrackRow: View {
    let track: TrackSummary
    let queue: [TrackSummary]
    @Environment(PlaybackStore.self) private var playback

    var body: some View {
        HStack(spacing: 8) {
            Button {
                playback.play(track, queue: queue)
            } label: {
                HStack(spacing: 11) {
                    MusicArtworkView(asset: track.artwork, cornerRadius: 12)
                        .frame(width: 46, height: 46)
                    VStack(alignment: .leading, spacing: 4) {
                        Text(track.title)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(playback.currentTrack?.id == track.id ? PisaTheme.brand : PisaTheme.text)
                            .lineLimit(1)
                        Text("\(track.artist) · \(track.album)")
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

            TrackRowMenu(track: track, queue: queue)
        }
        .padding(.vertical, 3)
    }
}

struct TrackRowMenu: View {
    let track: TrackSummary
    let queue: [TrackSummary]
    var symbol = "ellipsis"
    @Environment(PlaybackStore.self) private var playback

    var body: some View {
        Menu {
            Button { playback.play(track, queue: queue) } label: {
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

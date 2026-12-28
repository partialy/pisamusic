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
                        Image(systemName: playback.isPlaying ? "waveform" : "pause.circle")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(PisaTheme.brand)
                    }
                }
                .frame(minHeight: 48)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            Menu {
                Button("播放", systemImage: "play.fill") { playback.play(track, queue: queue) }
                Button("下一首播放", systemImage: "text.line.first.and.arrowtriangle.forward") { playback.enqueueNext(track) }
            } label: {
                Image(systemName: "ellipsis")
                    .font(.body.weight(.semibold))
                    .foregroundStyle(PisaTheme.secondary)
                    .frame(width: 32, height: 44)
                    .contentShape(Rectangle())
                    .accessibilityLabel("更多操作")
            }
        }
        .padding(.vertical, 3)
    }
}

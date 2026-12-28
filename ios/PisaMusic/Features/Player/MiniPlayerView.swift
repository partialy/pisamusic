import SwiftUI

struct MiniPlayerView: View {
    let playback: PlaybackStore
    let openPlayer: () -> Void

    var body: some View {
        HStack(spacing: 6) {
            Button(action: openPlayer) {
                HStack(spacing: 11) {
                    MusicArtworkView(asset: playback.currentTrack?.artwork ?? "DefaultTrackCover", cornerRadius: 10)
                        .frame(width: 42, height: 42)

                    VStack(alignment: .leading, spacing: 3) {
                        Text(playback.currentTrack?.title ?? "暂无播放")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(PisaTheme.text)
                            .lineLimit(1)
                        Text(playback.currentTrack?.artist ?? "打开播放器")
                            .font(.caption)
                            .foregroundStyle(PisaTheme.secondary)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 0)
                }
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(playback.currentTrack?.title ?? "暂无播放")
            .accessibilityHint("打开播放器")

            Button {
                playback.togglePlayback()
            } label: {
                Image(systemName: playback.isPlaying ? "pause.fill" : "play.fill")
                    .font(.system(size: 21, weight: .semibold))
                    .foregroundStyle(playback.canTogglePlayback ? PisaTheme.text : PisaTheme.tertiary)
                    .frame(width: 44, height: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(!playback.canTogglePlayback)
            .accessibilityLabel(playback.isPlaying ? "暂停" : "播放")

            Button {
                playback.playNext()
            } label: {
                Image(systemName: "forward.end.fill")
                    .font(.system(size: 20, weight: .semibold))
                    .foregroundStyle(playback.canPlayNext ? PisaTheme.text : PisaTheme.tertiary)
                    .frame(width: 44, height: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(!playback.canPlayNext)
            .accessibilityLabel("下一首")
        }
        .padding(.leading, 10)
        .padding(.trailing, 8)
        .padding(.vertical, 7)
    }
}

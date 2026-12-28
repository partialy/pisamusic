import Foundation
import SwiftUI

struct PlayerControlsView: View {
    @Environment(PlaybackStore.self) private var playback
    let openQueue: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 24) {
            VStack(alignment: .leading, spacing: 6) {
                Text(playback.currentTrack?.title ?? "暂无播放")
                    .font(.title.weight(.bold))
                Text(playback.currentTrack?.artist ?? "选择音乐开始播放")
                    .font(.subheadline)
                    .foregroundStyle(PisaTheme.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            TimelineView(.periodic(from: .now, by: 1)) { context in
                let duration = playback.currentTrack?.duration ?? 0
                let position = playback.position(at: context.date)

                VStack(spacing: 6) {
                    Slider(
                        value: Binding(get: { position }, set: { playback.seek(to: $0) }),
                        in: 0...max(duration, 1)
                    )
                    .tint(PisaTheme.brand)
                    .disabled(playback.currentTrack == nil)
                    .accessibilityLabel("播放进度")

                    HStack {
                        Text(format(position))
                        Spacer()
                        Text("-" + format(max(0, duration - position)))
                    }
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(PisaTheme.secondary)
                }
            }

            HStack(spacing: 38) {
                Button("上一首", systemImage: "backward.end.fill") { playback.playPrevious() }
                    .font(.system(size: 25, weight: .semibold))
                    .disabled(!playback.canPlayNext)

                Button(playback.isPlaying ? "暂停" : "播放", systemImage: playback.isPlaying ? "pause.fill" : "play.fill") {
                    playback.togglePlayback()
                }
                .font(.system(size: 38, weight: .semibold))
                .frame(width: 76, height: 76)
                .background(PisaTheme.brand, in: Circle())
                .foregroundStyle(.white)
                .disabled(!playback.canTogglePlayback)

                Button("下一首", systemImage: "forward.end.fill") { playback.playNext() }
                    .font(.system(size: 25, weight: .semibold))
                    .disabled(!playback.canPlayNext)
            }
            .labelStyle(.iconOnly)
            .buttonStyle(.plain)
            .frame(maxWidth: .infinity)

            Button(action: openQueue) {
                Label("播放队列", systemImage: "list.bullet")
                    .font(.subheadline.weight(.semibold))
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 9)
            }
            .buttonStyle(.glass)
        }
        .foregroundStyle(PisaTheme.text)
    }

    private func format(_ seconds: TimeInterval) -> String {
        let value = Int(max(0, seconds))
        return String(format: "%d:%02d", value / 60, value % 60)
    }
}

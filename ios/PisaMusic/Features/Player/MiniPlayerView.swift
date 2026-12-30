import SwiftUI

/// 仅对左侧「打开播放器」热区响应按压通知，避免点播放/下一首时压扁整条迷你播放器。
struct MiniPlayerOpenButtonStyle: ButtonStyle {
    var onPressedChanged: ((Bool) -> Void)? = nil

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .onChange(of: configuration.isPressed) { _, pressed in
                onPressedChanged?(pressed)
            }
    }
}

struct MiniPlayerView: View {
    let playback: PlaybackStore
    var showInlineArtist: Bool = true
    let openPlayer: () -> Void
    var onOpenPressedChanged: ((Bool) -> Void)? = nil
    var onCoverFrame: ((CGRect) -> Void)? = nil
    var onTitleFrame: ((CGRect) -> Void)? = nil
    var onControlsFrame: ((CGRect) -> Void)? = nil

    var body: some View {
        HStack(spacing: 6) {
            Button(action: openPlayer) {
                HStack(spacing: 11) {
                    MusicArtworkView(asset: playback.currentTrack?.artwork ?? "DefaultTrackCover", cornerRadius: 12)
                        .frame(width: 42, height: 42)
                        .onGeometryChange(for: CGRect.self) { proxy in
                            proxy.frame(in: .named(PlayerPresentationHostCoordinateSpace.name))
                        } action: { frame in
                            onCoverFrame?(frame)
                        }

                    HStack(spacing: 0) {
                        Text(playback.currentTrack?.title ?? "暂无播放")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(PisaTheme.text)
                            .lineLimit(1)

                        if showInlineArtist, let artist = playback.currentTrack?.artist, !artist.isEmpty {
                            Text(" - \(artist)")
                                .font(.caption)
                                .foregroundStyle(PisaTheme.secondary)
                                .lineLimit(1)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .onGeometryChange(for: CGRect.self) { proxy in
                        proxy.frame(in: .named(PlayerPresentationHostCoordinateSpace.name))
                    } action: { frame in
                        onTitleFrame?(frame)
                    }
                }
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(MiniPlayerOpenButtonStyle(onPressedChanged: onOpenPressedChanged))
            .accessibilityLabel(playback.currentTrack?.title ?? "暂无播放")
            .accessibilityHint("打开播放器")

            HStack(spacing: 0) {
                Button {
                    playback.togglePlayback()
                } label: {
                    Image(systemName: playback.isPlaying ? "pause.fill" : "play.fill")
                        .font(.system(size: 20, weight: .semibold))
                        .foregroundStyle(playback.canTogglePlayback ? PisaTheme.text : PisaTheme.tertiary)
                        .contentTransition(.symbolEffect(.replace))
                        .frame(width: 42, height: 42)
                        .contentShape(Rectangle())
                }
                .buttonStyle(PressScaleButtonStyle(pressedScale: 0.86))
                .disabled(!playback.canTogglePlayback)
                .accessibilityLabel(playback.isPlaying ? "暂停" : "播放")

                Button {
                    playback.playNext()
                } label: {
                    Image(systemName: "forward.end.fill")
                        .font(.system(size: 19, weight: .semibold))
                        .foregroundStyle(playback.canPlayNext ? PisaTheme.text : PisaTheme.tertiary)
                        .frame(width: 42, height: 42)
                        .contentShape(Rectangle())
                }
                .buttonStyle(PressScaleButtonStyle(pressedScale: 0.86))
                .disabled(!playback.canPlayNext)
                .accessibilityLabel("下一首")
            }
            .onGeometryChange(for: CGRect.self) { proxy in
                proxy.frame(in: .named(PlayerPresentationHostCoordinateSpace.name))
            } action: { frame in
                onControlsFrame?(frame)
            }
        }
        .padding(.leading, 10)
        .padding(.trailing, 8)
        .padding(.vertical, 7)
    }
}

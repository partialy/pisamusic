import SwiftUI

/// 只在封面和歌曲信息按下时缩放整条迷你播放器。
private struct MiniPlayerOpenButtonStyle: ButtonStyle {
    let onPressedChanged: (Bool) -> Void

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .onChange(of: configuration.isPressed) { _, pressed in
                onPressedChanged(pressed)
            }
    }
}

struct MiniPlayerView: View {
    let playback: PlaybackStore
    let layout: MiniPlayerLayout
    let openPlayer: () -> Void
    let onOpenPressedChanged: (Bool) -> Void
    let onCoverFrame: (CGRect) -> Void
    let onTitleFrame: (CGRect) -> Void
    let onControlsFrame: (CGRect) -> Void
    let onMoreAction: (PlayerMoreAction) -> Void

    @Environment(\.openAddTracks) private var openAddTracks
    @Environment(\.postMessage) private var postMessage
    @StoredPreference(PreferenceKeys.showTranslation) private var showTranslation
    @State private var isQueuePresented = false
    @State private var queueTab: PlaybackQueueTab = .queue

    var body: some View {
        HStack(spacing: layout.sectionSpacing) {
            if layout == .tablet {
                controls(layout.leadingControls)
            }

            Button(action: openPlayer) {
                HStack(spacing: MiniPlayerLayout.artworkSpacing) {
                    MusicArtworkView(
                        asset: playback.currentTrack?.artwork ?? "DefaultTrackCover",
                        cornerRadius: layout.coverCornerRadius,
                        remoteURL: playback.currentTrack?.remoteArtworkURL, reference: playback.currentTrack?.artworkReference
                    )
                    .frame(width: layout.coverSize, height: layout.coverSize)
                    .onGeometryChange(for: CGRect.self) { proxy in
                        proxy.frame(in: .named(PlayerPresentationHostCoordinateSpace.name))
                    } action: { frame in
                        onCoverFrame(frame)
                    }

                    trackMetadata
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
                }
                .frame(minHeight: MiniPlayerLayout.buttonSize)
                .contentShape(Rectangle())
            }
            .buttonStyle(MiniPlayerOpenButtonStyle(onPressedChanged: onOpenPressedChanged))
            .accessibilityLabel(playback.currentTrack?.title ?? "暂无播放")
            .accessibilityValue(playback.currentTrack?.artist ?? "")
            .accessibilityHint("打开播放器")

            controls(layout.trailingControls)
                .onGeometryChange(for: CGRect.self) { proxy in
                    proxy.frame(in: .named(PlayerPresentationHostCoordinateSpace.name))
                } action: { frame in
                    onControlsFrame(frame)
                }
        }
        .padding(.leading, layout.leadingInset)
        .padding(.trailing, layout.trailingInset)
        .frame(height: layout.height)
    }

    @ViewBuilder
    private var trackMetadata: some View {
        let artist = playback.isBuffering ? "正在加载" : (playback.playbackFailure != nil ? "播放失败 · 点击重试" : playback.currentTrack?.artist ?? "")
        if layout == .tablet {
            VStack(alignment: .leading, spacing: 2) {
                title
                if !artist.isEmpty {
                    Text(artist)
                        .font(.caption)
                        .foregroundStyle(PisaTheme.secondary)
                        .lineLimit(1)
                }
            }
        } else {
            HStack(spacing: 0) {
                title
                    .layoutPriority(1)
                if !artist.isEmpty {
                    Text(" - \(artist)")
                        .font(.caption)
                        .foregroundStyle(PisaTheme.secondary)
                        .lineLimit(1)
                }
            }
        }
    }

    private var title: some View {
        Text(playback.currentTrack?.title ?? "暂无播放")
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(PisaTheme.text)
            .lineLimit(1)
            .onGeometryChange(for: CGRect.self) { proxy in
                proxy.frame(in: .named(PlayerPresentationHostCoordinateSpace.name))
            } action: { frame in
                onTitleFrame(frame)
            }
    }

    private func controls(_ items: [MiniPlayerControl]) -> some View {
        HStack(spacing: layout.controlSpacing) {
            ForEach(items, id: \.self) { control in
                switch control {
                case .more:
                    PlayerMoreMenu(showTranslation: showTranslation, onAction: handleMoreAction, usesMiniPlayerTrigger: true)
                case .queue:
                    controlButton(control) {
                        queueTab = .queue
                        isQueuePresented = true
                    }
                    .popover(isPresented: $isQueuePresented) {
                        PlaybackQueuePanel(selection: $queueTab, isPopover: true)
                            .padding(.vertical, 12)
                            .frame(idealWidth: 360, maxWidth: 380, idealHeight: 400, maxHeight: 440)
                            .pisaPopoverSurface(cornerRadius: 24)
                            .preferredColorScheme(.dark)
                    }
                case .favorite:
                    controlButton(control, action: playback.toggleFavoriteCurrent)
                case .previous:
                    controlButton(control, action: playback.playPrevious)
                case .playPause:
                    controlButton(control, action: playback.togglePlayback)
                case .next:
                    controlButton(control, action: playback.playNext)
                case .mode:
                    controlButton(control, action: playback.togglePlayMode)
                }
            }
        }
        .fixedSize(horizontal: true, vertical: false)
    }

    private func controlButton(_ control: MiniPlayerControl, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            control.icon(in: playback, layout: layout)
                .foregroundStyle(control.tint(in: playback, primary: PisaTheme.text, secondary: PisaTheme.secondary,
                                              disabled: PisaTheme.tertiary))
                .frame(width: MiniPlayerLayout.buttonSize, height: MiniPlayerLayout.buttonSize)
                .contentShape(Rectangle())
        }
        .buttonStyle(PressScaleButtonStyle(pressedScale: 0.86))
        .disabled(!control.isEnabled(in: playback))
        .accessibilityLabel(control.accessibilityLabel(in: playback))
    }

    private func handleMoreAction(_ action: PlayerMoreAction) {
        switch action {
        case .favorite: playback.toggleFavoriteCurrent()
        case .addToPlaylist:
            if let track = playback.currentTrack { openAddTracks(.init(tracks: [track])) }
        case .appendQueue:
            if let track = playback.currentTrack { postMessage(playback.appendToQueue([track]).message(target: "播放队列")) }
        case .toggleTranslation: showTranslation.toggle()
        default: onMoreAction(action)
        }
    }
}

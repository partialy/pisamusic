import SwiftUI
import UIKit

/// 横屏 / iPad 分栏布局：
/// - 左侧常驻封面 + 标题/歌手/更多 + 胶囊进度 + 5 键播控 + 音量条；
/// - 右侧常驻歌词栏，收起歌词时左侧整栏丝滑平移动画居中；
/// - 底部工具行左侧「一起听 / 定时关闭」，右侧「歌词开关 / 播放队列」。
struct AppleLandscapePlayerLayout: View {
    @Environment(PlaybackStore.self) private var playback
    @Environment(PlayerPresentationCoordinator.self) private var presentation
    let lyricsExpanded: Bool
    let queueExpanded: Bool
    @Binding var queueTab: PlaybackQueueTab
    @Binding var remainingTimeMode: Bool
    @Binding var showTranslation: Bool
    @Binding var showRomanization: Bool
    var morphFrame: PlayerJellySpringMath.MorphFrame?
    let onCoverFrame: (CGRect, CGFloat) -> Void
    let onTitleFrame: (CGRect, CGFloat) -> Void
    let onTitleDragStateChanged: (Bool) -> Void
    var onSliderActiveChanged: ((Bool) -> Void)? = nil
    var onScrollStateChanged: ((Bool) -> Void)? = nil
    let onMore: (PlayerMoreAction) -> Void
    let onOpenQuality: () -> Void
    let onOpenTuning: () -> Void
    let onOpenListenTogether: () -> Void
    let onOpenSleepTimer: () -> Void
    let onOpenQueue: () -> Void
    let onToggleLyrics: () -> Void
    let onSeek: (TimeInterval) -> Void

    private var panelExpanded: Bool { lyricsExpanded || queueExpanded }

    var body: some View {
        GeometryReader { proxy in
            let layout = PlayerWideLayoutMetrics(size: proxy.size)

            VStack(spacing: PlayerWideLayoutMetrics.footerSpacing) {
                HStack(alignment: .top, spacing: panelExpanded ? layout.gap : 0) {
                    VStack(spacing: 0) {
                        AppleCoverCardView(
                            asset: playback.currentTrack?.artwork ?? "DefaultTrackCover",
                            size: layout.coverSize,
                            isPlaying: playback.isPlaying,
                            cornerRadius: layout.coverCornerRadius,
                            showReflection: false,
                            hideCardContent: morphFrame != nil,
                            onCoverFrame: onCoverFrame
                        )

                        Spacer(minLength: layout.minimumCoverGap)

                        VStack(spacing: 10) {
                            AppleTitleSwipeRow(
                                title: playback.currentTrack?.title ?? "暂无播放",
                                artist: playback.currentTrack?.artist ?? "选择音乐开始播放",
                                sourceTag: playback.currentTrack?.sourceTag,
                                switchDirection: playback.lastSwitchDirection,
                                switchRevision: playback.switchRevision,
                                canSwipe: morphFrame == nil,
                                titleFontSize: layout.titleFontSize,
                                artistFontSize: layout.artistFontSize,
                                hideTitle: morphFrame != nil,
                                moreButtonAlpha: morphFrame?.moreButtonAlpha ?? 1.0,
                                onTitleFrame: { onTitleFrame($0, layout.titleFontSize) },
                                onDragStateChanged: onTitleDragStateChanged,
                                onSwipeNext: { playback.playNext() },
                                onSwipePrevious: { playback.playPrevious() },
                                showTranslation: showTranslation,
                                onMore: onMore
                            )

                            AppleTransportControlsView(
                                remainingTimeMode: $remainingTimeMode,
                                showGalleryButton: false,
                                lyricsExpanded: lyricsExpanded,
                                showUtilityRow: false,
                                roomyTransport: layout.roomyControls,
                                progressBarAlpha: morphFrame?.progressBarAlpha ?? 1.0,
                                transportAlpha: morphFrame?.transportAlpha ?? 1.0,
                                volumeAlpha: morphFrame?.volumeAlpha ?? 1.0,
                                onSliderActiveChanged: onSliderActiveChanged,
                                onOpenQuality: onOpenQuality,
                                onOpenTuning: onOpenTuning,
                                onOpenListenTogether: onOpenListenTogether,
                                onToggleGallery: {},
                                onToggleLyrics: onToggleLyrics,
                                onOpenQueue: onOpenQueue
                            )
                        }
                        .frame(width: layout.leftColumnWidth)
                        .onGeometryChange(for: CGRect.self) {
                            $0.frame(in: .named(PlayerPresentationHostCoordinateSpace.name))
                        } action: { rect in
                            presentation.transportInteractionFrame = rect
                        }
                    }
                    .frame(width: layout.leftColumnWidth, height: layout.usableHeight, alignment: .top)

                    if queueExpanded {
                        PlaybackQueuePanel(selection: $queueTab)
                            .frame(width: layout.lyricsWidth, height: layout.usableHeight)
                            .opacity(morphFrame?.lyricsBodyAlpha ?? 1.0)
                            .transition(.opacity.combined(with: .move(edge: .trailing)))
                    } else if lyricsExpanded {
                        AppleLyricsListView(
                            track: playback.currentTrack,
                            showTranslation: $showTranslation,
                            showRomanization: $showRomanization,
                            roomyTypography: layout.roomyControls,
                            onScrollStateChanged: onScrollStateChanged,
                            onSeek: onSeek
                        )
                        .id(playback.currentTrack?.id)
                        .frame(width: layout.lyricsWidth, height: layout.usableHeight)
                        .opacity(morphFrame?.lyricsBodyAlpha ?? 1.0)
                        .transition(.opacity.combined(with: .move(edge: .trailing)))
                    }
                }
                .padding(.top, layout.stageTopInset)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                .animation(.spring(response: 0.48, dampingFraction: 0.84), value: panelExpanded)
                .animation(.easeInOut(duration: 0.22), value: queueExpanded)

                HStack {
                    HStack(spacing: 28) {
                        footerIcon("person.2.wave.2", label: "一起听", active: false, action: onOpenListenTogether)
                        footerIcon(
                            "alarm",
                            label: "定时关闭",
                            active: playback.sleepTimerMinutes != nil,
                            tint: playback.sleepTimerMinutes != nil ? Color(red: 0.20, green: 0.83, blue: 0.60) : nil,
                            action: onOpenSleepTimer
                        )
                    }

                    Spacer()

                    HStack(spacing: 20) {
                        footerIcon(
                            lyricsExpanded ? "quote.bubble.fill" : "quote.bubble",
                            label: "歌词",
                            active: lyricsExpanded,
                            action: onToggleLyrics
                        )
                        footerIcon("list.bullet", label: "播放队列", active: queueExpanded, action: onOpenQueue)
                    }
                }
                .frame(maxWidth: layout.contentWidth)
                .padding(.horizontal, 36)
                .frame(height: PlayerWideLayoutMetrics.footerHeight)
                .opacity(morphFrame?.bottomUtilityAlpha ?? 1.0)
            }
        }
    }

    private func footerIcon(
        _ symbol: String,
        label: String,
        active: Bool,
        tint: Color? = nil,
        action: @escaping () -> Void
    ) -> some View {
        Button {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            action()
        } label: {
            PisaIcon(symbol, size: 21)
                .foregroundStyle(tint ?? (active ? Color(red: 0.08, green: 0.09, blue: 0.12) : .white.opacity(0.78)))
                .frame(width: 40, height: 38)
                .background {
                    if active && tint == nil {
                        RoundedRectangle(cornerRadius: 11, style: .continuous)
                            .fill(.white.opacity(0.88))
                    }
                }
        }
        .buttonStyle(PressScaleButtonStyle(pressedScale: 0.88))
        .accessibilityLabel(label)
        .accessibilityAddTraits(active ? .isSelected : [])
    }
}

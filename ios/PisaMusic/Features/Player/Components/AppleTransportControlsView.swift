import SwiftUI
import UIKit

/// 底部播控面板：胶囊进度条、时间与音质徽章、倍速调音提示、5 键主播控、音量胶囊条与 4 键功能行。
struct AppleTransportControlsView: View {
    @Environment(PlaybackStore.self) private var playback
    @Binding var remainingTimeMode: Bool
    var showGalleryButton: Bool = true
    var galleryActive: Bool = false
    var lyricsExpanded: Bool = false
    var queueExpanded: Bool = false
    var showUtilityRow: Bool = true
    var roomyTransport: Bool = false
    var progressBarAlpha: Double = 1.0
    var transportAlpha: Double = 1.0
    var volumeAlpha: Double = 1.0
    var utilityAlpha: Double = 1.0
    var onSliderActiveChanged: ((Bool) -> Void)? = nil
    var onOpenQuality: () -> Void
    var onOpenTuning: () -> Void
    var onOpenListenTogether: () -> Void
    var onToggleGallery: () -> Void
    var onToggleLyrics: () -> Void
    var onOpenQueue: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            PlayerProgressControl(
                remainingTimeMode: $remainingTimeMode, onSliderActiveChanged: onSliderActiveChanged,
                onOpenQuality: onOpenQuality, onOpenTuning: onOpenTuning)
                .opacity(progressBarAlpha)

            transportRow
                .padding(.top, 10)
                .opacity(transportAlpha)

            PlayerVolumeControl(onSliderActiveChanged: onSliderActiveChanged)
                .padding(.top, 8)
                .opacity(volumeAlpha)

            if showUtilityRow {
                utilityRow
                    .padding(.top, 10)
                    .opacity(utilityAlpha)
            }
        }
        .foregroundStyle(.white)
    }

    private var transportRow: some View {
        let isLiked = playback.isFavorite(playback.currentTrack)

        return HStack(alignment: .center, spacing: 0) {
            Button {
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                playback.toggleFavoriteCurrent()
            } label: {
                PisaIcon(isLiked ? "heart.fill" : "heart", size: 24, weight: .semibold)
                    .foregroundStyle(isLiked ? Color(red: 1.0, green: 0.36, blue: 0.42) : .white.opacity(0.76))
                    .contentTransition(.opacity)
                    .frame(maxWidth: .infinity, minHeight: 44)
            }
            .buttonStyle(PressScaleButtonStyle(pressedScale: 0.86))
            .accessibilityLabel(isLiked ? "取消收藏" : "收藏")
            .disabled(!playback.canToggleFavorite(playback.currentTrack))

            Button {
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                playback.playPrevious()
            } label: {
                PlayerSkipIcon(direction: .previous, size: roomyTransport ? 40 : 28)
                    .foregroundStyle(playback.canPlayNext ? .white : .white.opacity(0.4))
                    .frame(maxWidth: .infinity, minHeight: 50)
            }
            .buttonStyle(PressScaleButtonStyle(pressedScale: 0.86))
            .disabled(!playback.canPlayNext)
            .accessibilityLabel("上一首")

            Button {
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                playback.togglePlayback()
            } label: {
                PlayerPlayPauseIcon(isPlaying: playback.wantsPlayback, size: roomyTransport ? 48 : 44)
                    .foregroundStyle(playback.canTogglePlayback ? .white : .white.opacity(0.4))
                    .frame(maxWidth: .infinity, minHeight: 60)
            }
            .buttonStyle(PressScaleButtonStyle(pressedScale: 0.86))
            .simultaneousGesture(
                LongPressGesture(minimumDuration: 0.5)
                    .onEnded { _ in
                        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                        onOpenTuning()
                    }
            )
            .disabled(!playback.canTogglePlayback)
            .accessibilityLabel(playback.wantsPlayback ? "暂停" : "播放")
            .accessibilityHint("长按打开倍速与升降调")

            Button {
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                playback.playNext()
            } label: {
                PlayerSkipIcon(direction: .next, size: roomyTransport ? 40 : 28)
                    .foregroundStyle(playback.canPlayNext ? .white : .white.opacity(0.4))
                    .frame(maxWidth: .infinity, minHeight: 50)
            }
            .buttonStyle(PressScaleButtonStyle(pressedScale: 0.86))
            .disabled(!playback.canPlayNext)
            .accessibilityLabel("下一首")

            Button {
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                playback.togglePlayMode()
            } label: {
                PisaIcon(playback.playMode.symbol, size: 22, weight: .semibold)
                    .foregroundStyle(playback.playMode == .order ? .white.opacity(0.76) : .white)
                    .frame(maxWidth: .infinity, minHeight: 44)
            }
            .buttonStyle(PressScaleButtonStyle(pressedScale: 0.86))
            .accessibilityLabel("播放模式：\(playback.playMode.title)")
        }
        .frame(height: roomyTransport ? 66 : 62)
    }

    private var utilityRow: some View {
        HStack {
            utilityButton(
                symbol: "person.2.wave.2",
                label: "一起听",
                active: false,
                action: onOpenListenTogether
            )

            if showGalleryButton {
                Spacer()
                utilityButton(
                    symbol: galleryActive ? "square.stack.fill" : "square.stack",
                    label: "画廊切歌",
                    active: galleryActive,
                    action: onToggleGallery
                )
            }

            Spacer()
            utilityButton(
                symbol: lyricsExpanded ? "quote.bubble.fill" : "quote.bubble",
                label: "歌词",
                active: lyricsExpanded,
                action: onToggleLyrics
            )

            Spacer()
            utilityButton(
                symbol: "list.bullet",
                label: "播放队列",
                active: queueExpanded,
                action: onOpenQueue
            )
        }
        .frame(height: 44)
    }

    private func utilityButton(symbol: String, label: String, active: Bool, action: @escaping () -> Void) -> some View {
        Button {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            action()
        } label: {
            PisaIcon(symbol, size: 21)
                .foregroundStyle(active ? Color(red: 0.08, green: 0.09, blue: 0.12) : .white.opacity(0.78))
                .frame(width: 40, height: 38)
                .background {
                    if active {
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

private struct PlayerProgressControl: View {
    @Environment(PlaybackStore.self) private var playback
    @Environment(\.playerVisualsActive) private var playerVisualsActive
    @Binding var remainingTimeMode: Bool
    var onSliderActiveChanged: ((Bool) -> Void)?
    let onOpenQuality: () -> Void
    let onOpenTuning: () -> Void

    @State private var isScrubbing = false
    @State private var scrubFraction: Double = 0

    var body: some View {
        TimelineView(.animation(minimumInterval: 0.25, paused: !playerVisualsActive || isScrubbing || !playback.isPlaying)) { context in
            let duration = max(playback.currentTrack?.duration ?? 0, 0)
            let livePosition = playback.position(at: context.date)
            let currentPosition = isScrubbing ? scrubFraction * duration : livePosition
            let fraction = duration > 0 ? (isScrubbing ? scrubFraction : livePosition / duration) : 0

            VStack(spacing: 2) {
                AppleCapsuleSlider(
                    value: fraction,
                    isEnabled: duration > 0,
                    onTouchActiveChanged: { active in
                        if !active { isScrubbing = false }
                        onSliderActiveChanged?(active)
                    },
                    onScrubStart: { start in
                        isScrubbing = true
                        scrubFraction = start
                    },
                    onScrubMove: { move in
                        scrubFraction = move
                    },
                    onScrubEnd: { end in
                        isScrubbing = false
                        if duration > 0 {
                            playback.seek(to: end * duration)
                        }
                    }
                )

                HStack {
                    Text(formatTime(currentPosition))
                        .font(.system(size: 12, weight: .medium).monospacedDigit())
                        .foregroundStyle(.white.opacity(0.62))

                    Spacer()

                    Button(action: onOpenQuality) {
                        Text(playback.qualityBadgeText)
                            .font(.system(size: 10.5, weight: .bold))
                            .foregroundStyle(.white.opacity(0.88))
                            .padding(.horizontal, 9)
                            .padding(.vertical, 3)
                            .background(.white.opacity(0.16), in: Capsule())
                    }
                    .buttonStyle(PressScaleButtonStyle(pressedScale: 0.92))
                    .accessibilityLabel("切换音质，当前\(playback.qualityBadgeText)")

                    Spacer()

                    Button {
                        remainingTimeMode.toggle()
                    } label: {
                        Text(remainingTimeMode && duration > 0
                             ? "-\(formatTime(max(0, duration - currentPosition)))"
                             : formatTime(duration))
                            .font(.system(size: 12, weight: .medium).monospacedDigit())
                            .foregroundStyle(.white.opacity(0.62))
                    }
                    .buttonStyle(PressScaleButtonStyle(pressedScale: 0.92))
                    .accessibilityLabel(remainingTimeMode ? "显示总时长" : "显示剩余时间")
                }

                if let tuningBadge = playback.tuning.badgeText {
                    Button(action: onOpenTuning) {
                        Text(tuningBadge)
                            .font(.system(size: 10.5, weight: .medium))
                            .foregroundStyle(.white.opacity(0.66))
                            .padding(.top, 2)
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }

    private func formatTime(_ seconds: TimeInterval) -> String {
        let total = Int(max(0, seconds))
        return String(format: "%d:%02d", total / 60, total % 60)
    }
}

private struct PlayerVolumeControl: View {
    @Environment(PlaybackStore.self) private var playback
    var onSliderActiveChanged: ((Bool) -> Void)?

    var body: some View {
        HStack(spacing: 10) {
            PisaIcon("speaker.fill", size: 20)
                .foregroundStyle(.white.opacity(0.58))

            AppleCapsuleSlider(
                value: playback.volume,
                isEnabled: true,
                onTouchActiveChanged: { active in
                    onSliderActiveChanged?(active)
                },
                onScrubMove: { fraction in
                    playback.setVolume(fraction)
                },
                onScrubEnd: { fraction in
                    playback.setVolume(fraction)
                }
            )

            PisaIcon("speaker.wave.3.fill", size: 20)
                .foregroundStyle(.white.opacity(0.62))
        }
        .frame(height: 30)
    }
}

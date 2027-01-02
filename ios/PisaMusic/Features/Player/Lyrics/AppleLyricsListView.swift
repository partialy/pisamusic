import SwiftUI

struct AppleLyricsListView: View {
    let track: TrackSummary?
    @Binding var showTranslation: Bool
    @Binding var showRomanization: Bool
    var isPureLyricsMode = false
    var onUserInteraction: (() -> Void)? = nil
    var onRestoreFromPure: (() -> Void)? = nil
    var onScrollStateChanged: ((Bool) -> Void)? = nil
    let onSeek: (TimeInterval) -> Void

    @Environment(PlaybackStore.self) private var playback
    @Environment(PlayerPresentationCoordinator.self) private var presentation
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.playerVisualsActive) private var playerVisualsActive
    @State private var interactionFrame = CGRect.zero
    private var preferences = PlayerLyricPreferences()

    private var lyrics: [LyricLine] { playback.currentLyrics }
    private var hasTranslation: Bool { lyrics.contains { $0.translation?.isEmpty == false } }
    private var hasRomanization: Bool { lyrics.contains { $0.romanization?.isEmpty == false } }
    private var effectiveSecondary: PlayerLyricSecondaryMode {
        if showRomanization { return hasRomanization ? .romanization : hasTranslation ? .translation : .off }
        if showTranslation { return hasTranslation ? .translation : hasRomanization ? .romanization : .off }
        return .off
    }

    init(
        track: TrackSummary?,
        showTranslation: Binding<Bool>,
        showRomanization: Binding<Bool>,
        isPureLyricsMode: Bool = false,
        onUserInteraction: (() -> Void)? = nil,
        onRestoreFromPure: (() -> Void)? = nil,
        onScrollStateChanged: ((Bool) -> Void)? = nil,
        onSeek: @escaping (TimeInterval) -> Void
    ) {
        self.track = track
        _showTranslation = showTranslation
        _showRomanization = showRomanization
        self.isPureLyricsMode = isPureLyricsMode
        self.onUserInteraction = onUserInteraction
        self.onRestoreFromPure = onRestoreFromPure
        self.onScrollStateChanged = onScrollStateChanged
        self.onSeek = onSeek
    }

    private var outro: PlayerLyricOutro? {
        guard preferences.outroEnabled, preferences.style != .accompanist else { return nil }
        return PlayerLyricOutro.make(lines: lyrics, track: track, format: playback.lyricState.document?.format)
    }

    var body: some View {
        if lyrics.isEmpty {
            Group {
                switch playback.lyricState {
                case .loading: ProgressView("正在加载歌词…")
                case .failed:
                    ContentUnavailableView {
                        Label("歌词加载失败", systemImage: "exclamationmark.circle")
                    } actions: {
                        Button("重试") { playback.retryLyrics() }.buttonStyle(.bordered)
                    }
                default: ContentUnavailableView("暂无歌词", systemImage: "music.note")
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else {
            GeometryReader { viewport in
                PlayerLyricCanvasViewport(
                    lines: lyrics,
                    style: preferences.canvasStyle(
                        secondary: effectiveSecondary, reduceMotion: reduceMotion,
                        untimed: playback.lyricState.document?.format == .plain),
                    outro: outro,
                    isPlaying: playback.isPlaying,
                    rate: playback.tuning.speed,
                    renderingActive: scenePhase == .active && presentation.isActive && playerVisualsActive,
                    isPureMode: isPureLyricsMode,
                    position: { playback.position() },
                    onSeek: { time in
                        guard track?.id == playback.currentTrack?.id else { return }
                        onSeek(time)
                    },
                    onInteraction: { onUserInteraction?() },
                    onRestore: { onRestoreFromPure?() },
                    onScrollState: { onScrollStateChanged?($0) }
                )
                .mask {
                    let height = max(1, viewport.size.height)
                    let accompanist = preferences.style == .accompanist
                    let position = preferences.parameters(for: preferences.style).accompanistPosition
                    let top = accompanist ? (position == .top ? 0 : min(0.3, 20 / height)) : min(0.25, 24 / height)
                    let bottom =
                        accompanist ? (position == .bottom ? 0 : min(0.4, 100 / height)) : min(0.25, 28 / height)
                    LinearGradient(
                        stops: [
                            .init(color: top == 0 ? .white : .clear, location: 0),
                            .init(color: .white, location: top),
                            .init(color: .white, location: 1 - bottom),
                            .init(color: bottom == 0 ? .white : .clear, location: 1),
                        ], startPoint: .top, endPoint: .bottom)
                }
                .accessibilityIdentifier("player.lyrics.viewport")
            }
            .onGeometryChange(for: CGRect.self) {
                $0.frame(in: .named(PlayerPresentationHostCoordinateSpace.name))
            } action: { rect in
                interactionFrame = rect
                presentation.lyricsInteractionFrame = rect
            }
            .onDisappear {
                onScrollStateChanged?(false)
                if presentation.lyricsInteractionFrame == interactionFrame { presentation.lyricsInteractionFrame = nil }
            }

            .overlay(alignment: .bottomTrailing) {
                if hasTranslation || hasRomanization {
                    PlayerSecondaryLyricControls(
                        hasTranslation: hasTranslation,
                        hasRomanization: hasRomanization,
                        showTranslation: $showTranslation,
                        showRomanization: $showRomanization,
                        onInteraction: { onUserInteraction?() }
                    )
                    .padding(.bottom, 10)
                    .opacity(isPureLyricsMode ? 0 : 1)
                    .allowsHitTesting(!isPureLyricsMode)
                    .accessibilityHidden(isPureLyricsMode)
                }
            }
        }
    }
}

import SwiftUI
import UIKit

private struct LyricLineFramesKey: PreferenceKey {
    nonisolated static let defaultValue: [Int: CGRect] = [:]

    nonisolated static func reduce(value: inout [Int: CGRect], nextValue: () -> [Int: CGRect]) {
        value.merge(nextValue(), uniquingKeysWith: { _, latest in latest })
    }
}

struct AppleLyricsListView: View {
    private enum Focus: Hashable {
        case line(Int)
        case interlude(Int)
    }

    let track: TrackSummary?
    @Binding var showTranslation: Bool
    @Binding var showRomanization: Bool
    var roomyTypography = false
    var isPureLyricsMode = false
    var onUserInteraction: (() -> Void)? = nil
    var onRestoreFromPure: (() -> Void)? = nil
    var onScrollStateChanged: ((Bool) -> Void)? = nil
    let onSeek: (TimeInterval) -> Void

    @Environment(PlaybackStore.self) private var playback
    @Environment(PlayerPresentationCoordinator.self) private var presentation
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    private var preferences = PlayerLyricPreferences()

    @State private var focus: Focus?
    @State private var isAnimatingLine = true
    @State private var isBrowsing = false
    @State private var isScrollTouchActive = false
    @State private var lineFrames: [Int: CGRect] = [:]
    @State private var interactionFrame = CGRect.zero
    @State private var resumeFollowTask: Task<Void, Never>?

    private let scrollCoordinateSpace = "PisaLyricsScrollViewport"
    private var lyrics: [LyricLine] { playback.currentLyrics }
    private var parameters: PlayerLyricStyleParameters { preferences.parameters(for: preferences.style) }
    private var alignment: PlayerLyricAlignment {
        preferences.style == .accompanist ? parameters.accompanistAlignment : preferences.alignment
    }
    private var focusAnchor: CGFloat {
        preferences.style == .accompanist ? parameters.accompanistPosition.fraction : 0.5
    }
    private var untimed: Bool { playback.lyricState.document?.format == .plain }

    init(
        track: TrackSummary?,
        showTranslation: Binding<Bool>,
        showRomanization: Binding<Bool>,
        roomyTypography: Bool = false,
        isPureLyricsMode: Bool = false,
        onUserInteraction: (() -> Void)? = nil,
        onRestoreFromPure: (() -> Void)? = nil,
        onScrollStateChanged: ((Bool) -> Void)? = nil,
        onSeek: @escaping (TimeInterval) -> Void
    ) {
        self.track = track
        _showTranslation = showTranslation
        _showRomanization = showRomanization
        self.roomyTypography = roomyTypography
        self.isPureLyricsMode = isPureLyricsMode
        self.onUserInteraction = onUserInteraction
        self.onRestoreFromPure = onRestoreFromPure
        self.onScrollStateChanged = onScrollStateChanged
        self.onSeek = onSeek
    }

    var body: some View {
        VStack(spacing: 0) {
            if lyrics.isEmpty {
                Group {
                    switch playback.lyricState {
                    case .loading: ProgressView("正在加载歌词…")
                    case .failed:
                        ContentUnavailableView {
                            Label("歌词加载失败", systemImage: "exclamationmark.circle")
                        } actions: {
                            Button("重试") { playback.retryLyrics() }
                                .buttonStyle(.bordered)
                        }
                    default: ContentUnavailableView("暂无歌词", systemImage: "music.note")
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                let interludes = untimed ? [] : PlayerLyricTiming.interludes(in: lyrics)
                GeometryReader { viewport in
                    let initial = focusAt(playback.position(), interludes: interludes)
                    lyricScroll(height: viewport.size.height, focus: focus ?? initial, interludes: interludes)
                        .background {
                            TimelineView(.animation(minimumInterval: 0.10, paused: !playback.isPlaying || untimed)) { clock in
                                let time = playback.position(at: clock.date)
                                let next = focusAt(time, interludes: interludes)
                                let animating = shouldAnimateLine(at: time, focus: next)
                                Color.clear
                                    .onAppear { focus = next; isAnimatingLine = animating }
                                    .onChange(of: next) { _, value in focus = value }
                                    .onChange(of: animating) { _, value in isAnimatingLine = value }
                            }
                            .allowsHitTesting(false)
                            .accessibilityHidden(true)
                        }
                }
                .onGeometryChange(for: CGRect.self) {
                    $0.frame(in: .named(PlayerPresentationHostCoordinateSpace.name))
                } action: { rect in
                    interactionFrame = rect
                    presentation.lyricsInteractionFrame = rect
                }
                .onDisappear {
                    resumeFollowTask?.cancel()
                    if isScrollTouchActive { setScrollTouchActive(false) }
                    if presentation.lyricsInteractionFrame == interactionFrame {
                        presentation.lyricsInteractionFrame = nil
                    }
                }

                if lyrics.contains(where: { $0.translation?.isEmpty == false || $0.romanization?.isEmpty == false }) {
                    PlayerSecondaryLyricControls(
                        hasTranslation: lyrics.contains { $0.translation?.isEmpty == false },
                        hasRomanization: lyrics.contains { $0.romanization?.isEmpty == false },
                        showTranslation: $showTranslation,
                        showRomanization: $showRomanization,
                        onInteraction: { onUserInteraction?() }
                    )
                    .opacity(isPureLyricsMode ? 0 : 1)
                    .frame(height: isPureLyricsMode ? 0 : 48, alignment: .top)
                    .clipped()
                    .allowsHitTesting(!isPureLyricsMode)
                    .accessibilityHidden(isPureLyricsMode)
                    .layoutPriority(1)
                }
            }
        }
    }

    private func focusAt(_ time: TimeInterval, interludes: [PlayerLyricInterlude]) -> Focus {
        guard !untimed else { return .line(0) }
        if let gap = interludes.first(where: { $0.start <= time && time < $0.end }) { return .interlude(gap.nextLineIndex) }
        return .line(PlayerLyricTiming.activeIndex(in: lyrics, at: time) ?? -1)
    }

    private func shouldAnimateLine(at time: TimeInterval, focus: Focus) -> Bool {
        guard case .line(let index) = focus, lyrics.indices.contains(index), !untimed else { return false }
        let line = lyrics[index]
        let next = lyrics.indices.contains(index + 1) ? lyrics[index + 1].time : (track?.duration ?? line.time + 2.2)
        let end = line.endTime ?? line.words?.map { $0.start + $0.duration }.max() ?? min(next, line.time + 2.2)
        return time < end
    }

    private func lyricScroll(height: CGFloat, focus: Focus, interludes: [PlayerLyricInterlude]) -> some View {
        let highlightedIndex: Int?
        let interlude: PlayerLyricInterlude?
        switch focus {
        case .line(let index): highlightedIndex = index >= 0 ? index : nil; interlude = nil
        case .interlude(let index): highlightedIndex = nil; interlude = interludes.first { $0.nextLineIndex == index }
        }
        let time = playback.position()
        return ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: roomyTypography ? 29 : 22) {
                    ForEach(lyrics.indices, id: \.self) { index in
                        if let interlude, interlude.nextLineIndex == index {
                            TimelineView(.animation(minimumInterval: 1.0 / 30, paused: !playback.isPlaying || reduceMotion)) { clock in
                                interludeDots(interlude, at: playback.position(at: clock.date))
                            }
                            .id(Focus.interlude(index))
                        }

                        Button {
                            seek(to: index, using: proxy)
                        } label: {
                            lyricRow(index, highlightedIndex: highlightedIndex, time: time)
                                .frame(maxWidth: .infinity, alignment: alignment.viewAlignment)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(PressScaleButtonStyle(pressedScale: 0.985))
                        .accessibilityLabel(lyrics[index].text)
                        .accessibilityHint(isPureLyricsMode ? "显示播放控件" : untimed ? "" : "跳到此句")
                        .background {
                            GeometryReader { geometry in
                                Color.clear.preference(
                                    key: LyricLineFramesKey.self,
                                    value: isBrowsing ? [index: geometry.frame(in: .named(scrollCoordinateSpace))] : [:]
                                )
                            }
                            .allowsHitTesting(false)
                        }
                        .id(Focus.line(index))
                    }
                }
                .padding(.horizontal, 26)
                .padding(.top, height * focusAnchor)
                .padding(.bottom, height * (1 - focusAnchor))
            }
            .coordinateSpace(name: scrollCoordinateSpace)
            .scrollIndicators(.hidden)
            .clipped()
            .mask {
                let safeHeight = max(1, height)
                LinearGradient(
                    stops: [
                        .init(color: .clear, location: 0),
                        .init(color: .white, location: min(0.25, 24 / safeHeight)),
                        .init(color: .white, location: 1 - min(0.25, 28 / safeHeight)),
                        .init(color: .clear, location: 1)
                    ],
                    startPoint: .top,
                    endPoint: .bottom
                )
            }
            .contentShape(Rectangle())
            .accessibilityIdentifier("player.lyrics.viewport")
            .simultaneousGesture(TapGesture().onEnded {
                if isPureLyricsMode { onRestoreFromPure?() }
            })
            .onPreferenceChange(LyricLineFramesKey.self) { lineFrames = $0 }
            .onScrollPhaseChange { _, phase in
                switch phase {
                case .tracking, .interacting, .decelerating:
                    resumeFollowTask?.cancel()
                    setScrollTouchActive(true)
                    if phase != .tracking { isBrowsing = true }
                case .idle:
                    setScrollTouchActive(false)
                    if isBrowsing && !untimed { scheduleResumeFollow(using: proxy, interludes: interludes) }
                default:
                    break
                }
            }
            .onAppear { center(focus, using: proxy, animated: false) }
            .onChange(of: focus) { _, focus in
                if !untimed && !isBrowsing && !isScrollTouchActive { center(focus, using: proxy, animated: true) }
            }
            .onChange(of: height.rounded()) { _, _ in
                if !isBrowsing && !isScrollTouchActive { center(focus, using: proxy, animated: false) }
            }
            .onChange(of: showTranslation) { _, _ in
                recenterAfterLayout(focus, height: height, using: proxy)
            }
            .onChange(of: showRomanization) { _, _ in
                recenterAfterLayout(focus, height: height, using: proxy)
            }
            .onChange(of: preferences.fontSize) { _, _ in
                recenterAfterLayout(focus, height: height, using: proxy)
            }
            .onChange(of: focusAnchor) { _, _ in
                recenterAfterLayout(focus, height: height, using: proxy)
            }
            .onChange(of: parameters.accompanistFontSize) { _, _ in
                recenterAfterLayout(focus, height: height, using: proxy)
            }
        }
    }

    private func lyricRow(_ index: Int, highlightedIndex: Int?, time: TimeInterval) -> some View {
        var line = lyrics[index]
        if !preferences.wordTiming { line.words = nil }
        let highlighted = untimed || index == highlightedIndex
        let nearFocus = abs(index - (highlightedIndex ?? index))
        let parameters = self.parameters
        let fontSize: CGFloat = CGFloat(preferences.style == .accompanist ? parameters.accompanistFontSize : preferences.fontSize) + (roomyTypography ? 4 : 0)
        let font = Font.system(size: fontSize + (highlighted && !untimed ? 4 : 0),
                               weight: preferences.style == .accompanist && !parameters.bold ? .regular : .bold)
        let lineEnd = line.endTime ?? (lyrics.indices.contains(index + 1) ? lyrics[index + 1].time : (track?.duration ?? line.time))
        let lastWordEnd = line.endTime ?? line.words?.map { $0.start + $0.duration }.max() ?? line.time

        return VStack(alignment: alignment.viewAlignment.horizontal, spacing: 5) {
            if showRomanization, let romanization = line.romanization, !romanization.isEmpty {
                secondaryLine(romanization, size: 13, highlighted: highlighted, time: time, start: line.time, end: lastWordEnd)
            }

            if highlighted && !untimed {
                PlayerLyricEffectText(
                    line: line,
                    end: lineEnd,
                    font: font,
                    style: preferences.style,
                    emphasizesLongWords: preferences.longWordEmphasis,
                    framesPerSecond: preferences.framesPerSecond,
                    animates: playback.isPlaying && isAnimatingLine,
                    position: { playback.position(at: $0) }
                )
            } else {
                Text(line.text)
                    .font(font)
                    .foregroundStyle(preferences.style == .accompanist ? PlayerLyricStyleParameters.color(parameters.sung) : .white)
            }

            if showTranslation, let translation = line.translation, !translation.isEmpty {
                secondaryLine(translation, size: roomyTypography ? 17 : 15, highlighted: highlighted,
                              time: time, start: line.time, end: lastWordEnd)
            }
        }
        .multilineTextAlignment(alignment.textAlignment)
        .opacity(highlighted ? 1 : min(0.88, preferences.inactiveOpacity + (isBrowsing ? 0.26 : 0)))
        .blur(radius: preferences.inactiveBlur && !highlighted && !isBrowsing && !reduceMotion
              ? min(2.5, 0.75 + Double(nearFocus) * 0.35) : 0)
        .animation(reduceMotion ? nil : .easeOut(duration: 0.24), value: highlighted)
        .animation(reduceMotion ? nil : .easeOut(duration: 0.2), value: isBrowsing)
    }

    @ViewBuilder
    private func secondaryLine(
        _ text: String, size: CGFloat, highlighted: Bool, time: TimeInterval, start: TimeInterval, end: TimeInterval
    ) -> some View {
        let line = Text(text).font(.system(size: size, weight: .medium))
        if highlighted && !reduceMotion && preferences.style != .accompanist && end > start && isAnimatingLine {
            TimelineView(.animation(minimumInterval: 0.1, paused: !playback.isPlaying || !isAnimatingLine)) { clock in
                let progress = PlayerLyricTiming.progress(at: playback.position(at: clock.date), start: start, duration: end - start)
                line.foregroundStyle(LinearGradient(
                    stops: [
                        .init(color: .white.opacity(0.86), location: max(0, progress - 0.06)),
                        .init(color: .white.opacity(0.52), location: min(1, progress + 0.06))
                    ],
                    startPoint: .leading,
                    endPoint: .trailing
                ))
            }
        } else {
            line.foregroundStyle(.white.opacity(highlighted ? 0.86 : 0.74))
        }
    }

    private func interludeDots(_ gap: PlayerLyricInterlude, at time: TimeInterval) -> some View {
        let elapsed = time - gap.start
        let progress = PlayerLyricTiming.progress(at: time, start: gap.start, duration: gap.end - gap.start - 0.65)
        let opacity = min(1, min(elapsed / 0.48, (gap.end - time) / 0.42))
        let scale = 1.02 - 0.14 * cos(elapsed * 2 * .pi / 3)
        let parameters = preferences.parameters(for: preferences.style)
        let accompanist = preferences.style == .accompanist
        let count = accompanist ? parameters.dotsCount : 3
        let size = accompanist ? parameters.dotsSize : 11
        let color = accompanist ? PlayerLyricStyleParameters.color(parameters.dotsColor) : .white
        return HStack(spacing: accompanist ? parameters.dotsSpacing : 9) {
            ForEach(0..<count, id: \.self) { index in
                Circle()
                    .fill(color.opacity(0.25 + 0.75 * min(1, max(0, progress * Double(count) - Double(index)))))
                    .frame(width: size, height: size)
            }
        }
        .scaleEffect(reduceMotion ? 1 : scale, anchor: .leading)
        .frame(height: 32)
        .frame(maxWidth: .infinity, alignment: alignment.viewAlignment)
        .opacity(reduceMotion ? 1 : opacity)
        .allowsHitTesting(false)
        .accessibilityLabel("间奏")
    }

    private func setScrollTouchActive(_ active: Bool) {
        guard isScrollTouchActive != active else { return }
        isScrollTouchActive = active
        onScrollStateChanged?(active)
        if active { onUserInteraction?() }
    }

    private func centeredLine(in height: CGFloat) -> Int? {
        let visible = lineFrames.filter { lyrics.indices.contains($0.key) && $0.value.maxY > 0 && $0.value.minY < height }
        return visible.min { lhs, rhs in
            let left = abs(lhs.value.midY - height * focusAnchor)
            let right = abs(rhs.value.midY - height * focusAnchor)
            return left == right ? lhs.key < rhs.key : left < right
        }?.key
    }

    private func seek(to index: Int, using proxy: ScrollViewProxy) {
        guard !isPureLyricsMode else {
            onRestoreFromPure?()
            return
        }
        guard !untimed, lyrics.indices.contains(index), track?.id == playback.currentTrack?.id else { return }
        resumeFollowTask?.cancel()
        isBrowsing = false
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        onSeek(lyrics[index].time)
        center(.line(index), using: proxy, animated: true)
        onUserInteraction?()
    }

    private func scheduleResumeFollow(using proxy: ScrollViewProxy, interludes: [PlayerLyricInterlude]) {
        resumeFollowTask?.cancel()
        resumeFollowTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(3))
            guard !Task.isCancelled, !isScrollTouchActive, track?.id == playback.currentTrack?.id else { return }
            let time = playback.position()
            let interlude = interludes.first { $0.start <= time && time < $0.end }
            let focus = interlude.map { Focus.interlude($0.nextLineIndex) }
                ?? .line(PlayerLyricTiming.activeIndex(in: lyrics, at: time) ?? 0)
            isBrowsing = false
            center(focus, using: proxy, animated: true)
        }
    }

    private func recenterAfterLayout(_ focus: Focus, height: CGFloat, using proxy: ScrollViewProxy) {
        let target = isBrowsing ? (centeredLine(in: height).map(Focus.line) ?? focus) : focus
        Task { @MainActor in
            await Task.yield()
            guard !isScrollTouchActive, track?.id == playback.currentTrack?.id else { return }
            center(target, using: proxy, animated: true)
        }
    }

    private func center(_ focus: Focus, using proxy: ScrollViewProxy, animated: Bool) {
        withAnimation(animated && !reduceMotion ? .spring(response: 0.5, dampingFraction: 0.86) : nil) {
            let target = focus == .line(-1) ? Focus.line(0) : focus
            proxy.scrollTo(target, anchor: UnitPoint(x: 0.5, y: focusAnchor))
        }
    }
}

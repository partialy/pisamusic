import SwiftUI
import UIKit

private struct LyricLineFramesKey: PreferenceKey {
    nonisolated static let defaultValue: [Int: CGRect] = [:]

    nonisolated static func reduce(value: inout [Int: CGRect], nextValue: () -> [Int: CGRect]) {
        value.merge(nextValue(), uniquingKeysWith: { _, latest in latest })
    }
}

/// 时间戳模拟歌词视图：
/// - 当前行放大加粗高亮，非当前行柔和淡化与微弱景深；
/// - 上下渐隐遮罩；自动平滑跟随当前播放行；
/// - 手动滚动时实时追踪视口中线最近的歌词行，居中时间定位条同步刷新并支持一键跳播；
/// - 右下角提供两节「音 / 译」液态玻璃药丸开关。
struct AppleLyricsListView: View {
    let lyrics: [LyricLine]
    let currentTime: TimeInterval
    @Binding var showTranslation: Bool
    @Binding var showRomanization: Bool
    var bottomPadding: CGFloat = 24
    var roomyTypography = false
    var isPureLyricsMode: Bool = false
    var onUserInteraction: (() -> Void)? = nil
    var onScrollStateChanged: ((Bool) -> Void)? = nil
    let onSeek: (TimeInterval) -> Void

    @State private var isUserScrolling = false
    @State private var viewportHeight: CGFloat = 0
    @State private var lineFrames: [Int: CGRect] = [:]
    @State private var resumeFollowTask: Task<Void, Never>? = nil

    private let scrollCoordinateSpace = "PisaLyricsScrollViewport"
    private var followAnchor: UnitPoint { UnitPoint(x: 0.5, y: roomyTypography ? 0.39 : 0.34) }

    private var activeIndex: Int {
        guard !lyrics.isEmpty else { return 0 }
        var matched = 0
        for (index, line) in lyrics.enumerated() {
            if line.time <= currentTime + 0.15 {
                matched = index
            } else {
                break
            }
        }
        return matched
    }

    private var hasTranslation: Bool {
        lyrics.contains { ($0.translation?.isEmpty == false) }
    }

    private var hasRomanization: Bool {
        lyrics.contains { ($0.romanization?.isEmpty == false) }
    }

    var body: some View {
        ZStack {
            if lyrics.isEmpty {
                VStack(spacing: 12) {
                    PisaIcon("music.note", size: 38, weight: .semibold)
                        .foregroundStyle(.white.opacity(0.45))
                    Text("暂无歌词")
                        .font(.headline)
                        .foregroundStyle(.white.opacity(0.68))
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(alignment: .leading, spacing: roomyTypography ? 30 : 24) {
                            Spacer()
                                .frame(height: 80)

                            ForEach(Array(lyrics.enumerated()), id: \.element.id) { index, line in
                                let isActive = index == activeIndex
                                let distance = abs(index - activeIndex)
                                let lineOpacity = isActive ? 1.0 : max(0.28, 0.56 - Double(distance - 1) * 0.12)

                                Button {
                                    guard !isPureLyricsMode else {
                                        onUserInteraction?()
                                        return
                                    }
                                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                                    onSeek(line.time)
                                    resumeAutoFollow()
                                    onUserInteraction?()
                                } label: {
                                    VStack(alignment: .leading, spacing: 5) {
                                        if showRomanization, let rom = line.romanization, !rom.isEmpty {
                                            Text(rom)
                                                .font(.system(size: isActive ? 13 : 12, weight: .medium))
                                                .foregroundStyle(.white.opacity(isActive ? 0.72 : 0.45))
                                        }

                                        Text(line.text)
                                            .font(.system(size: roomyTypography ? (isActive ? 34 : 29) : (isActive ? 26 : 22), weight: .bold))
                                            .foregroundStyle(.white)
                                            .multilineTextAlignment(.leading)

                                        if showTranslation, let trans = line.translation, !trans.isEmpty {
                                            Text(trans)
                                                .font(.system(size: roomyTypography ? (isActive ? 17 : 15.5) : (isActive ? 15 : 14), weight: .medium))
                                                .foregroundStyle(.white.opacity(isActive ? 0.78 : 0.48))
                                                .multilineTextAlignment(.leading)
                                        }
                                    }
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .opacity(lineOpacity)
                                    .blur(radius: isPureLyricsMode || isActive || isUserScrolling ? 0 : min(1.8, Double(distance - 1) * 0.45))
                                    .scaleEffect(isActive ? 1.0 : 0.96, anchor: .leading)
                                    .animation(.easeOut(duration: 0.34), value: activeIndex)
                                }
                                .buttonStyle(.plain)
                                .id(index)
                                .background {
                                    GeometryReader { geo in
                                        Color.clear.preference(
                                            key: LyricLineFramesKey.self,
                                            value: [index: geo.frame(in: .named(scrollCoordinateSpace))]
                                        )
                                    }
                                }
                            }

                            Spacer()
                                .frame(height: 180 + bottomPadding)
                        }
                        .padding(.horizontal, 26)
                    }
                    .coordinateSpace(name: scrollCoordinateSpace)
                    .onPreferenceChange(LyricLineFramesKey.self) { frames in
                        lineFrames = frames
                    }
                    .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { h in
                        viewportHeight = h
                    }
                    .scrollIndicators(.hidden)
                    .mask {
                        LinearGradient(
                            stops: [
                                .init(color: .clear, location: 0.0),
                                .init(color: .white, location: 0.10),
                                .init(color: .white, location: 0.86),
                                .init(color: .clear, location: 1.0),
                            ],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    }
                    .onScrollPhaseChange { _, newPhase in
                        if newPhase == .interacting || newPhase == .decelerating {
                            isUserScrolling = true
                            onScrollStateChanged?(true)
                            onUserInteraction?()
                            resumeFollowTask?.cancel()
                        } else if newPhase == .idle {
                            onScrollStateChanged?(false)
                            scheduleResumeFollow()
                        }
                    }
                    .onChange(of: activeIndex) { _, newValue in
                        guard !isUserScrolling else { return }
                        withAnimation(.easeInOut(duration: 0.48)) {
                            proxy.scrollTo(newValue, anchor: followAnchor)
                        }
                    }
                    .onChange(of: showTranslation) { _, _ in
                        recenterLyrics(using: proxy)
                    }
                    .onChange(of: showRomanization) { _, _ in
                        recenterLyrics(using: proxy)
                    }
                    .onAppear {
                        proxy.scrollTo(activeIndex, anchor: followAnchor)
                    }
                }
            }

            if isUserScrolling, !isPureLyricsMode, let previewLine {
                centerSeekOverlay(line: previewLine)
                    .transition(.opacity)
            }

            if (hasTranslation || hasRomanization) && !isPureLyricsMode {
                VStack {
                    Spacer()
                    HStack {
                        Spacer()
                        secondaryLyricTogglePill
                    }
                    .padding(.trailing, 20)
                    .padding(.bottom, max(12, bottomPadding + 8))
                }
                .zIndex(2)
                .transition(.opacity)
            }
        }
        .onDisappear {
            resumeFollowTask?.cancel()
            if isUserScrolling { onScrollStateChanged?(false) }
        }
    }

    private var previewLine: LyricLine? {
        guard viewportHeight > 0 else { return nil }
        let targetY = viewportHeight * 0.5
        let closest = lineFrames.lazy.filter { index, frame in
            lyrics.indices.contains(index) && frame.maxY > 0 && frame.minY < viewportHeight
        }.min { lhs, rhs in
            let left = abs(lhs.value.midY - targetY)
            let right = abs(rhs.value.midY - targetY)
            return left == right ? lhs.key < rhs.key : left < right
        }
        return closest.map { lyrics[$0.key] }
    }

    private func centerSeekOverlay(line: LyricLine) -> some View {
        Button {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            onSeek(line.time)
            resumeAutoFollow()
        } label: {
            HStack(spacing: 8) {
                Text(formatTime(line.time))
                    .font(.system(size: 11, weight: .semibold).monospacedDigit())
                    .foregroundStyle(.white.opacity(0.88))

                Rectangle()
                    .fill(.white.opacity(0.35))
                    .frame(height: 1)

                PisaIcon("play.fill", size: 14, weight: .bold)
                    .foregroundStyle(.white)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 6)
            .nativeGlassSurface(in: Capsule(), interactive: true, tint: .white.opacity(0.12))
            .padding(.horizontal, 18)
        }
        .buttonStyle(.plain)
    }

    private var secondaryLyricTogglePill: some View {
        HStack(spacing: 0) {
            if hasRomanization {
                toggleChip(title: "音", isOn: $showRomanization)
            }
            if hasRomanization && hasTranslation {
                Rectangle()
                    .fill(.white.opacity(0.24))
                    .frame(width: 1, height: 14)
            }
            if hasTranslation {
                toggleChip(title: "译", isOn: $showTranslation)
            }
        }
        .background {
            // 玻璃仅负责绘制，内部按钮各自接收真实触摸事件。
            Color.clear
                .frame(height: 36)
                .nativeGlassSurface(in: Capsule(), tint: .black.opacity(0.16))
                .allowsHitTesting(false)
        }
    }

    private func toggleChip(title: String, isOn: Binding<Bool>) -> some View {
        Button {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            isOn.wrappedValue.toggle()
            onUserInteraction?()
        } label: {
            Text(title)
                .font(.system(size: 12, weight: .bold))
                .foregroundStyle(isOn.wrappedValue ? .white : .white.opacity(0.5))
                .frame(width: 36, height: 30)
                .background(isOn.wrappedValue ? .white.opacity(0.24) : .clear, in: Capsule())
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(title == "译" ? "译文开关" : "音译开关")
        .accessibilityValue(isOn.wrappedValue ? "已开启" : "已关闭")
        .accessibilityAddTraits(isOn.wrappedValue ? .isSelected : [])
    }

    private func recenterLyrics(using proxy: ScrollViewProxy) {
        guard !isUserScrolling else { return }
        Task { @MainActor in
            await Task.yield()
            guard !isUserScrolling else { return }
            withAnimation(.easeInOut(duration: 0.24)) {
                proxy.scrollTo(activeIndex, anchor: followAnchor)
            }
        }
    }

    private func scheduleResumeFollow() {
        resumeFollowTask?.cancel()
        resumeFollowTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(3))
            guard !Task.isCancelled else { return }
            withAnimation(.easeOut(duration: 0.25)) {
                isUserScrolling = false
            }
        }
    }

    private func resumeAutoFollow() {
        resumeFollowTask?.cancel()
        withAnimation(.easeOut(duration: 0.25)) {
            isUserScrolling = false
        }
    }

    private func formatTime(_ seconds: TimeInterval) -> String {
        let total = Int(max(0, seconds))
        return String(format: "%d:%02d", total / 60, total % 60)
    }
}

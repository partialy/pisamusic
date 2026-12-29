import SwiftUI
import UIKit

/// 标题与歌手行：
/// - 支持在文字区左右橡皮筋拖动切歌（过 30% 切换并轻震动，否则回弹）；
/// - 外部切歌时呈现上下方向感知的滚筒交接动效（歌名与歌手 40ms 错峰，连切自动取消旧任务）。
struct AppleTitleSwipeRow: View {
    private struct TrackText {
        let title: String
        let artist: String
        let sourceTag: String?
    }

    let title: String
    let artist: String
    let sourceTag: String?
    let switchDirection: TrackSwitchDirection
    let switchRevision: Int
    var canSwipe: Bool = true
    var titleFontSize: CGFloat = 21
    var artistFontSize: CGFloat = 16
    var hideTitle: Bool = false
    var moreButtonAlpha: Double = 1.0
    var stageNamespace: Namespace.ID? = nil
    var onTitleFrame: ((CGRect) -> Void)? = nil
    var onDragStateChanged: ((Bool) -> Void)? = nil
    let onSwipeNext: () -> Void
    let onSwipePrevious: () -> Void
    let onMore: () -> Void

    @State private var dragOffsetX: CGFloat = 0
    @State private var isDraggingSwipe = false
    @State private var crossedHaptic = false
    @State private var containerWidth: CGFloat = 260
    @State private var displayedTrack: TrackText?
    @State private var pendingSwipeTrack: TrackText?
    @State private var titleRollOffset: CGFloat = 0
    @State private var titleRollAlpha: Double = 1
    @State private var artistRollOffset: CGFloat = 0
    @State private var artistRollAlpha: Double = 1
    @State private var rollTask: Task<Void, Never>? = nil
    @State private var swipeTask: Task<Void, Never>? = nil

    private let switchThresholdFraction: CGFloat = 0.30
    private let maxPullFraction: CGFloat = 0.42
    private let rubberStiffness: CGFloat = 0.85

    private var trackText: TrackText {
        TrackText(title: title, artist: artist, sourceTag: sourceTag)
    }

    var body: some View {
        HStack(alignment: .center, spacing: 12) {
            matchedTitleBlock
                .frame(maxWidth: .infinity, alignment: .leading)
                .clipped()
                .opacity(hideTitle ? 0 : dragAlpha)
                .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width in
                    containerWidth = max(180, width)
                }
                .onGeometryChange(for: CGRect.self) { proxy in
                    proxy.frame(in: .named(PlayerPresentationHostCoordinateSpace.expandedName))
                } action: { rect in
                    onTitleFrame?(rect)
                }
                .accessibilityHidden(hideTitle)
                .contentShape(Rectangle())
                .gesture(swipeGesture)

            matchedMoreButton
                .opacity(moreButtonAlpha)
        }
        .onAppear { resetTrackAnimation() }
        .onDisappear {
            resetTrackAnimation()
            if isDraggingSwipe {
                isDraggingSwipe = false
                onDragStateChanged?(false)
            }
        }
        .onChange(of: switchRevision) { _, _ in
            handleTrackChanged()
        }
    }

    @ViewBuilder
    private var matchedTitleBlock: some View {
        if let stageNamespace, !hideTitle {
            titleTextBlock
                .matchedGeometryEffect(id: "playerTitleBlock", in: stageNamespace)
        } else {
            titleTextBlock
        }
    }

    private var titleTextBlock: some View {
        let track = displayedTrack ?? trackText
        return VStack(alignment: .leading, spacing: 5) {
            Text(track.title)
                .font(.system(size: titleFontSize, weight: .bold))
                .foregroundStyle(.white)
                .lineLimit(1)
                .offset(x: dragOffsetX, y: titleRollOffset)
                .opacity(titleRollAlpha)

            HStack(spacing: 6) {
                Text(track.artist)
                    .font(.system(size: artistFontSize, weight: .regular))
                    .foregroundStyle(.white.opacity(0.72))
                    .lineLimit(1)

                if let tag = track.sourceTag, !tag.isEmpty {
                    Text(tag)
                        .font(.system(size: 10, weight: .semibold))
                        .foregroundStyle(.white.opacity(0.88))
                        .padding(.horizontal, 6)
                        .padding(.vertical, 1.5)
                        .background(.white.opacity(0.18), in: Capsule())
                }
            }
            .offset(x: dragOffsetX, y: artistRollOffset)
            .opacity(artistRollAlpha)
        }
    }

    @ViewBuilder
    private var matchedMoreButton: some View {
        if let stageNamespace {
            moreButton
                .matchedGeometryEffect(id: "playerMoreButton", in: stageNamespace)
        } else {
            moreButton
        }
    }

    private var moreButton: some View {
        Button(action: onMore) {
            Image(systemName: "ellipsis")
                .font(.system(size: 15, weight: .bold))
                .foregroundStyle(.white)
                .frame(width: 34, height: 34)
                .nativeGlassSurface(in: Circle(), interactive: true, tint: .white.opacity(0.14))
        }
        .buttonStyle(PressScaleButtonStyle(pressedScale: 0.88))
        .accessibilityLabel("更多操作")
    }

    private var dragAlpha: Double {
        let ratio = min(0.32, abs(dragOffsetX) / max(containerWidth * 0.85, 1))
        return Double(max(0.68, 1 - ratio))
    }

    private var swipeGesture: some Gesture {
        DragGesture(minimumDistance: 12, coordinateSpace: .local)
            .onChanged { value in
                guard canSwipe else { return }
                let dx = value.translation.width
                let dy = value.translation.height
                if !isDraggingSwipe {
                    guard abs(dx) > abs(dy) * 1.15 else { return }
                    resetTrackAnimation()
                    isDraggingSwipe = true
                    onDragStateChanged?(true)
                }

                let span = max(180, containerWidth)
                dragOffsetX = rubberBandOffset(dx, span: span)
                let crossed = abs(dx) / span >= switchThresholdFraction
                if crossed && !crossedHaptic {
                    crossedHaptic = true
                    UISelectionFeedbackGenerator().selectionChanged()
                } else if !crossed && crossedHaptic {
                    crossedHaptic = false
                }
            }
            .onEnded { value in
                guard isDraggingSwipe || canSwipe else { return }
                let wasDragging = isDraggingSwipe
                isDraggingSwipe = false
                if wasDragging {
                    onDragStateChanged?(false)
                }
                guard wasDragging else { return }

                let dx = value.translation.width
                let span = max(180, containerWidth)
                crossedHaptic = false

                if abs(dx) / span >= switchThresholdFraction {
                    let isNext = dx < 0
                    let exitSign: CGFloat = isNext ? -1 : 1
                    withAnimation(.easeIn(duration: 0.14)) {
                        dragOffsetX = exitSign * span * 0.45
                        titleRollAlpha = 0
                        artistRollAlpha = 0
                    }
                    swipeTask = Task { @MainActor in
                        try? await Task.sleep(for: .milliseconds(140))
                        guard !Task.isCancelled else { return }
                        if let pendingSwipeTrack { displayedTrack = pendingSwipeTrack }
                        pendingSwipeTrack = nil
                        swipeTask = nil
                        dragOffsetX = -exitSign * span * 0.28
                        withAnimation(.spring(response: 0.30, dampingFraction: 0.82)) {
                            dragOffsetX = 0
                            titleRollAlpha = 1
                            artistRollAlpha = 1
                        }
                    }
                    if isNext { onSwipeNext() } else { onSwipePrevious() }
                } else {
                    withAnimation(.spring(response: 0.32, dampingFraction: 0.76)) {
                        dragOffsetX = 0
                    }
                }
            }
    }

    private func handleTrackChanged() {
        let incomingTrack = trackText
        if swipeTask != nil {
            pendingSwipeTrack = incomingTrack
            return
        }
        if isDraggingSwipe {
            displayedTrack = incomingTrack
            return
        }
        rollTask?.cancel()
        let dirSign: CGFloat = switchDirection == .previous ? -1 : 1
        let distance: CGFloat = 13

        withAnimation(.easeIn(duration: 0.13)) {
            titleRollOffset = -dirSign * distance
            titleRollAlpha = 0
        }
        rollTask = Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(40))
            guard !Task.isCancelled else { return }
            withAnimation(.easeIn(duration: 0.13)) {
                artistRollOffset = -dirSign * distance
                artistRollAlpha = 0
            }
            try? await Task.sleep(for: .milliseconds(110))
            guard !Task.isCancelled else { return }
            displayedTrack = incomingTrack
            titleRollOffset = dirSign * distance
            artistRollOffset = dirSign * distance
            withAnimation(.spring(response: 0.28, dampingFraction: 0.84)) {
                titleRollOffset = 0
                titleRollAlpha = 1
            }
            try? await Task.sleep(for: .milliseconds(40))
            guard !Task.isCancelled else { return }
            withAnimation(.spring(response: 0.28, dampingFraction: 0.84)) {
                artistRollOffset = 0
                artistRollAlpha = 1
            }
            rollTask = nil
        }
    }

    private func resetTrackAnimation() {
        rollTask?.cancel()
        swipeTask?.cancel()
        rollTask = nil
        swipeTask = nil
        pendingSwipeTrack = nil
        displayedTrack = trackText
        dragOffsetX = 0
        titleRollOffset = 0
        artistRollOffset = 0
        titleRollAlpha = 1
        artistRollAlpha = 1
        crossedHaptic = false
    }

    private func rubberBandOffset(_ rawDx: CGFloat, span: CGFloat) -> CGFloat {
        guard rawDx != 0, span > 0 else { return 0 }
        let maxVisual = span * maxPullFraction
        let absDx = abs(rawDx)
        let damped = maxVisual * (1 - 1 / (1 + (absDx / maxVisual) * rubberStiffness))
        return (rawDx >= 0 ? 1 : -1) * damped
    }
}

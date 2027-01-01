import SwiftUI
import UIKit

/// 竖屏 3D 内凹弧面大封面画廊切歌视图：
/// - 居中主封面正向全尺寸压住左右相邻折转封面（±24° Y 轴透视）；
/// - 每张卡片佩戴 iOS 大圆角玻璃外框与 7pt 间隔悬浮倒影；
/// - 拖动途中实时回传 previewIndex 刷新计数胶囊，松手轻震动吸附切歌。
struct AppleCoverGalleryView: View {
    let tracks: [TrackSummary]
    let currentIndex: Int
    @Binding var previewIndex: Int
    let cardSize: CGFloat
    var sideReveal: Double = 1.0
    var hideCenterCard: Bool = false
    var stageNamespace: Namespace.ID? = nil
    var onDragStateChanged: ((Bool) -> Void)? = nil
    var onCenterCardFrame: ((CGRect) -> Void)? = nil
    let onSelectIndex: (Int) -> Void
    let onExitGallery: () -> Void

    @State private var scrollPosition: Double = 0
    @State private var dragStartPosition: Double? = nil
    @State private var lastHapticIndex: Int = -1

    private let cornerRadius: CGFloat = 22

    var body: some View {
        let clampedPos = tracks.isEmpty ? 0 : min(Double(tracks.count - 1), max(0, scrollPosition))
        let baseCenter = Int(clampedPos.rounded())
        let lower = max(0, baseCenter - 2)
        let upper = min(max(0, tracks.count - 1), baseCenter + 2)
        let stride = max(cardSize * 0.90, 1)

        ZStack {
            if !tracks.isEmpty {
                ForEach(lower...upper, id: \.self) { index in
                    let track = tracks[index]
                    let relPos = Double(index) - clampedPos
                    let transform = AppleCoverGalleryMath.computePageTransform(position: relPos)
                    let isCenter = abs(relPos) < 0.08
                    let isSide = abs(relPos) > 0.2
                    let sideFactor = isSide ? sideReveal : 1.0
                    let sideOffset = (1.0 - sideReveal) * cardSize * 0.45 * (relPos >= 0 ? 1 : -1)
                    let baseOffsetX = CGFloat(relPos) * stride + CGFloat(transform.translationXFactor) * cardSize

                    galleryCard(track: track, isCenter: isCenter)
                        .scaleEffect(transform.scale)
                        .rotation3DEffect(
                            .degrees(transform.rotationYDeg),
                            axis: (x: 0, y: 1, z: 0),
                            anchor: .center,
                            perspective: 0.36
                        )
                        .offset(x: baseOffsetX + (isSide ? sideOffset : 0))
                        .opacity((hideCenterCard && isCenter) ? 0 : transform.alpha * sideFactor)
                        .zIndex(transform.translationZFactor)
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .contentShape(Rectangle())
        .gesture(
            DragGesture(minimumDistance: 8, coordinateSpace: .local)
                .onChanged { value in
                    guard !tracks.isEmpty else { return }
                    if dragStartPosition == nil {
                        guard abs(value.translation.width) > abs(value.translation.height) * 1.15 else { return }
                        dragStartPosition = scrollPosition
                        onDragStateChanged?(true)
                    }
                    let start = dragStartPosition ?? scrollPosition
                    let deltaPages = Double(-value.translation.width / stride)
                    let raw = start + deltaPages
                    let maxIdx = Double(max(0, tracks.count - 1))
                    let next: Double
                    if raw < 0 {
                        next = raw * 0.28
                    } else if raw > maxIdx {
                        next = maxIdx + (raw - maxIdx) * 0.28
                    } else {
                        next = raw
                    }
                    scrollPosition = next
                    let nearest = Int(min(maxIdx, max(0, next)).rounded())
                    if nearest != previewIndex {
                        previewIndex = nearest
                    }
                    if nearest != lastHapticIndex {
                        lastHapticIndex = nearest
                        UISelectionFeedbackGenerator().selectionChanged()
                    }
                }
                .onEnded { value in
                    guard let start = dragStartPosition else { return }
                    dragStartPosition = nil
                    onDragStateChanged?(false)
                    guard !tracks.isEmpty else { return }
                    let maxIdx = Double(max(0, tracks.count - 1))
                    let predictedPages = Double(-value.predictedEndTranslation.width / stride)

                    let targetRaw = (start + predictedPages).rounded()
                    let clampedTarget = min(maxIdx, max(0, targetRaw))
                    let targetIndex = Int(clampedTarget)
                    previewIndex = targetIndex

                    withAnimation(.spring(response: 0.38, dampingFraction: 0.82)) {
                        scrollPosition = clampedTarget
                    }
                    if targetIndex != currentIndex {
                        onSelectIndex(targetIndex)
                    }
                }
        )
        .onAppear {
            scrollPosition = Double(currentIndex)
            previewIndex = currentIndex
            lastHapticIndex = currentIndex
        }
        .onDisappear {
            if dragStartPosition != nil { onDragStateChanged?(false) }
        }
        .onChange(of: currentIndex) { _, newValue in
            guard dragStartPosition == nil else { return }
            lastHapticIndex = newValue
            previewIndex = newValue
            withAnimation(.spring(response: 0.38, dampingFraction: 0.82)) {
                scrollPosition = Double(newValue)
            }
        }
    }

    private func galleryCard(track: TrackSummary, isCenter: Bool) -> some View {
        let reflectionHeight = max(44, cardSize * AppleCoverGalleryMath.galleryReflectionHeightRatio)
        let reflectionGap = AppleCoverGalleryMath.reflectionGap

        return ZStack(alignment: .center) {
            AppleCoverReflectionView(asset: track.artwork, cornerRadius: cornerRadius, coverSize: cardSize, remoteURL: track.remoteArtworkURL, reference: track.artworkReference)
                .offset(y: (cardSize + reflectionHeight) * 0.5 + reflectionGap)
                .opacity(isCenter ? 0.90 : 0.62)

            matchedGalleryArtwork(track: track, isCenter: isCenter)
                .onGeometryChange(for: CGRect.self) { proxy in
                    proxy.frame(in: .named(PlayerPresentationHostCoordinateSpace.expandedName))
                } action: { rect in
                    if isCenter && !hideCenterCard && rect.width > 10 {
                        onCenterCardFrame?(rect)
                    }
                }
        }
        .frame(width: cardSize, height: cardSize)
        .offset(y: -(reflectionGap + reflectionHeight) * 0.35)
    }

    @ViewBuilder
    private func matchedGalleryArtwork(track: TrackSummary, isCenter: Bool) -> some View {
        let base = galleryArtworkBody(track: track, isCenter: isCenter)
        if isCenter, let stageNamespace, !hideCenterCard {
            base.matchedGeometryEffect(id: "playerCover", in: stageNamespace)
        } else {
            base
        }
    }

    private func galleryArtworkBody(track: TrackSummary, isCenter: Bool) -> some View {
        ZStack {
            ArtworkImage(asset: track.artwork, remoteURL: track.remoteArtworkURL, reference: track.artworkReference, pixelSize: 720)
                .frame(width: cardSize, height: cardSize)
                .clipped()

            RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                .strokeBorder(.white.opacity(0.30), lineWidth: 0.8)
        }
        .frame(width: cardSize, height: cardSize)
        .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
        .shadow(color: .black.opacity(isCenter ? 0.44 : 0.26), radius: isCenter ? 24 : 12, y: 10)
        .contentShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
        .onTapGesture(count: 2) {
            guard isCenter else { return }
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            onExitGallery()
        }
        .onLongPressGesture(minimumDuration: 0.42) {
            guard isCenter else { return }
            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
            onExitGallery()
        }
    }
}

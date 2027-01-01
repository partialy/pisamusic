import SwiftUI
import UIKit

/// 居中大封面卡片：iOS 大圆角玻璃高光边框、柔和顶角反光蒙层、播停弹性缩放与双击/长按手势。
struct AppleCoverCardView: View {
    let asset: String
    let size: CGFloat
    let isPlaying: Bool
    var cornerRadius: CGFloat = 22
    var showReflection: Bool = true
    var reflectionAlpha: Double = 1.0
    var hideCardContent: Bool = false
    var stageNamespace: Namespace.ID? = nil
    var onCoverFrame: ((CGRect, CGFloat) -> Void)? = nil
    var onDoubleTap: (() -> Void)? = nil
    var onLongPress: (() -> Void)? = nil
    var remoteURL: URL? = nil
    var reference: ArtworkReference? = nil

    private let pausedScale: CGFloat = 0.86

    var body: some View {
        let scale = isPlaying ? 1.0 : pausedScale
        let reflectionHeight = max(44, size * AppleCoverGalleryMath.galleryReflectionHeightRatio)
        let reflectionGap = AppleCoverGalleryMath.reflectionGap

        ZStack(alignment: .center) {
            if showReflection {
                AppleCoverReflectionView(asset: asset, cornerRadius: cornerRadius, coverSize: size, remoteURL: remoteURL, reference: reference)
                    .scaleEffect(x: scale, y: scale, anchor: .top)
                    .offset(y: (size * scale + reflectionHeight) * 0.5 + reflectionGap)
                    .opacity((isPlaying ? 0.94 : 0.68) * reflectionAlpha)
            }

            matchedCoverSurface
                .frame(width: size, height: size)
                .onGeometryChange(for: CGRect.self) { proxy in
                    proxy.frame(in: .named(PlayerPresentationHostCoordinateSpace.expandedName))
                } action: { rect in
                    onCoverFrame?(rect, cornerRadius * rect.width / max(size, 1))
                }
                .scaleEffect(scale)
                .shadow(
                    color: .black.opacity(isPlaying ? 0.42 : 0.24),
                    radius: isPlaying ? 28 : 10,
                    x: 0,
                    y: isPlaying ? 14 : 6
                )
                .opacity(hideCardContent ? 0 : 1)
                .allowsHitTesting(!hideCardContent)
                .accessibilityHidden(hideCardContent)
                .contentShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
                .onTapGesture(count: 2) {
                    guard !hideCardContent, let onDoubleTap else { return }
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    onDoubleTap()
                }
                .onLongPressGesture(minimumDuration: 0.42) {
                    guard !hideCardContent, let onLongPress else { return }
                    UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                    onLongPress()
                }
        }
        .frame(width: size, height: size)
        .animation(.spring(response: 0.46, dampingFraction: 0.78), value: isPlaying)
    }

    @ViewBuilder
    private var matchedCoverSurface: some View {
        if let stageNamespace, !hideCardContent {
            artworkSurface
                .matchedGeometryEffect(id: "playerCover", in: stageNamespace)
        } else {
            artworkSurface
        }
    }

    private var artworkSurface: some View {
        ZStack {
            ArtworkImage(asset: asset, remoteURL: remoteURL, reference: reference, pixelSize: 720)
                .frame(width: size, height: size)
                .clipped()

            RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                .fill(
                    LinearGradient(
                        colors: [.white.opacity(0.14), .clear, .black.opacity(0.08)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                )
                .allowsHitTesting(false)

            RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                .strokeBorder(
                    LinearGradient(
                        colors: [.white.opacity(0.34), .white.opacity(0.08), .white.opacity(0.18)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    ),
                    lineWidth: 0.8
                )
                .allowsHitTesting(false)
        }
        .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
    }
}

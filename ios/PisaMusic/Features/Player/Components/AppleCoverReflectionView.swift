import SwiftUI

/// 极轻量封面镜像倒影视图：截取封面底部条带垂直翻转、柔焦模糊并渐隐融入流光底盘。
struct AppleCoverReflectionView: View {
    let asset: String
    var cornerRadius: CGFloat = 22
    var coverSize: CGFloat
    var remoteURL: URL? = nil
    var reference: ArtworkReference? = nil

    var body: some View {
        let reflectionHeight = max(44, coverSize * AppleCoverGalleryMath.galleryReflectionHeightRatio)

        GeometryReader { _ in
            ArtworkImage(asset: asset, remoteURL: remoteURL, reference: reference, pixelSize: 720)
                .frame(width: coverSize, height: coverSize)
                .scaleEffect(x: 1, y: -1)
                // 垂直翻转后原图底边位于顶部，因此必须用 alignment: .top 截取底部镜像条带。
                .frame(width: coverSize, height: reflectionHeight, alignment: .top)
                .clipped()
                .blur(radius: 5.5)
                .mask {
                    LinearGradient(
                        stops: [
                            .init(color: .white.opacity(0.46), location: 0.0),
                            .init(color: .white.opacity(0.18), location: 0.44),
                            .init(color: .clear, location: 1.0),
                        ],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                }
                .clipShape(
                    UnevenRoundedRectangle(
                        topLeadingRadius: cornerRadius,
                        bottomLeadingRadius: 0,
                        bottomTrailingRadius: 0,
                        topTrailingRadius: cornerRadius,
                        style: .continuous
                    )
                )
        }
        .frame(width: coverSize, height: reflectionHeight)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

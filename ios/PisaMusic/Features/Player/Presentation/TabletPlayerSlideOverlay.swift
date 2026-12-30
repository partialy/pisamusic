import SwiftUI

/// iPad 播放页整块随手指位移，封面、歌词、播控始终使用完整布局。
struct TabletPlayerSlideOverlay: View {
    let destination: CGRect
    let safeArea: EdgeInsets

    @Environment(PlayerPresentationCoordinator.self) private var presentation
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        if presentation.isActive {
            let progress = presentation.progress
            let verticalOffset = destination.height * CGFloat(1 - progress)
            let topCornerRadius = min(24, verticalOffset)
            ZStack(alignment: .topLeading) {
                Color.black
                    .opacity(0.20 * progress)
                    .allowsHitTesting(false)

                NowPlayingView(
                    safeArea: safeArea,
                    close: { presentation.dismiss(reduceMotion: reduceMotion) }
                )
                .frame(width: destination.width, height: destination.height)
                // 完全展开时填满窗口；仅滑动露出上缘时需要圆角。
                .clipShape(UnevenRoundedRectangle(
                    topLeadingRadius: topCornerRadius,
                    topTrailingRadius: topCornerRadius,
                    style: .continuous
                ))
                .offset(y: verticalOffset)
            }
            .frame(width: destination.width, height: destination.height, alignment: .topLeading)
            .clipped()
            .modifier(PlayerDismissGestureModifier(travelDistance: destination.height))
        }
    }
}

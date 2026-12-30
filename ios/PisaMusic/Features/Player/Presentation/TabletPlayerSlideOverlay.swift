import SwiftUI

/// iPad 播放页整块随手指位移，封面、歌词、播控始终使用完整布局。
struct TabletPlayerSlideOverlay: View {
    let destination: CGRect
    let safeArea: EdgeInsets

    @Environment(PlayerPresentationCoordinator.self) private var presentation
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var stableLayout: WindowLayout?

    private struct WindowLayout: Equatable {
        let size: CGSize
        let safeArea: EdgeInsets
    }

    var body: some View {
        let window = WindowLayout(size: destination.size, safeArea: safeArea)
        // 入场时安全区的动态重叠不参与内部布局；窗口旋转或缩放时仍重新适配。
        let layout = stableLayout?.size == window.size ? stableLayout ?? window : window
        ZStack(alignment: .topLeading) {
            if presentation.isActive {
                slideContent(layout: layout)
            }
        }
        .frame(width: window.size.width, height: window.size.height, alignment: .topLeading)
        .onChange(of: window, initial: true) { _, next in
            if !presentation.isActive || stableLayout?.size != next.size {
                stableLayout = next
            }
        }
        .onChange(of: presentation.isActive) { _, active in
            if !active { stableLayout = window }
        }
    }

    private func slideContent(layout: WindowLayout) -> some View {
        let progress = presentation.progress
        let verticalOffset = destination.height * CGFloat(1 - progress)
        let topCornerRadius = min(24, verticalOffset)
        return ZStack(alignment: .topLeading) {
            Color.black
                .opacity(0.20 * progress)
                .allowsHitTesting(false)

            NowPlayingView(
                safeArea: layout.safeArea,
                viewportSize: layout.size,
                close: { presentation.dismiss(reduceMotion: reduceMotion) }
            )
            .transaction { transaction in
                if presentation.isTransitioning {
                    transaction.animation = nil
                    transaction.disablesAnimations = true
                }
            }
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

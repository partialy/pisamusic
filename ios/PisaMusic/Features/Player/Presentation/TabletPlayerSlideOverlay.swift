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
            ZStack(alignment: .topLeading) {
                Color.black
                    .opacity(0.20 * progress)
                    .allowsHitTesting(false)

                NowPlayingView(
                    safeArea: safeArea,
                    close: { presentation.dismiss(reduceMotion: reduceMotion) }
                )
                .frame(width: destination.width, height: destination.height)
                .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
                .offset(y: destination.height * CGFloat(1 - progress))
            }
            .frame(width: destination.width, height: destination.height, alignment: .topLeading)
            .clipped()
            .modifier(PlayerDismissGestureModifier(travelDistance: destination.height))
        }
    }
}

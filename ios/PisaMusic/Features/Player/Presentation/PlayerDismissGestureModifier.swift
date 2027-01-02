import SwiftUI

/// 两种播放页过渡共用下拉手势，纵向滚动和横向切歌仍由各自内容接管。
struct PlayerDismissGestureModifier: ViewModifier {
    let travelDistance: CGFloat

    @Environment(PlayerPresentationCoordinator.self) private var presentation
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var dragStartProgress: Double = 1
    @State private var dragAnchorY: CGFloat = 0
    @GestureState private var isDismissGestureActive = false

    func body(content: Content) -> some View {
        content
            .contentShape(Rectangle())
            .simultaneousGesture(interactiveDismissGesture)
            .defersSystemGestures(on: .top)
            .onChange(of: isDismissGestureActive) { _, active in
                guard !active, presentation.isDragging else { return }
                // 系统取消手势时也要完成收起或回弹。
                Task { @MainActor in
                    await Task.yield()
                    guard !isDismissGestureActive, presentation.isDragging else { return }
                    finishDismissDrag(velocityY: 0)
                }
            }
    }

    private var interactiveDismissGesture: some Gesture<DragGesture.Value> {
        DragGesture(minimumDistance: 8, coordinateSpace: .named(PlayerPresentationHostCoordinateSpace.name))
            .updating($isDismissGestureActive) { _, active, _ in
                active = true
            }
            .onChanged { value in
                if !presentation.isDragging {
                    guard presentation.canBeginDismiss(at: value.startLocation, translation: value.translation) else { return }
                    let interruptsTransition = presentation.isSpringRunning || presentation.isTransitioning
                    dragStartProgress = presentation.progress
                    dragAnchorY = value.startLocation.y
                    presentation.beginInteractiveDrag(fromInterrupt: interruptsTransition)
                }

                let delta = value.location.y - dragAnchorY
                let nextProgress = PlayerJellySpringMath.progressFromFingerDrag(
                    startProgress: dragStartProgress,
                    dragDeltaY: delta,
                    travelDistance: travelDistance
                )
                // 触边维持手势并重锚，反拉即刻 1:1 响应无死区。
                if (nextProgress <= 0 && delta > 0) || (nextProgress >= 1 && delta < 0) {
                    dragStartProgress = nextProgress
                    dragAnchorY = value.location.y
                }
                presentation.updateInteractiveDrag(progress: nextProgress)
            }
            .onEnded { value in
                guard presentation.isDragging else { return }
                presentation.updateInteractiveDrag(progress: PlayerJellySpringMath.progressFromFingerDrag(
                    startProgress: dragStartProgress,
                    dragDeltaY: value.location.y - dragAnchorY,
                    travelDistance: travelDistance
                ))
                finishDismissDrag(velocityY: value.velocity.height)
            }
    }

    private func finishDismissDrag(velocityY: CGFloat) {
        presentation.finishInteractiveDrag(velocityY: velocityY, travelDistance: travelDistance, reduceMotion: reduceMotion)
    }
}

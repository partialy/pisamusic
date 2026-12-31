import SwiftUI
import UIKit

/// 通用详情抽屉只处理布局、跟手滑动及收起。
struct DetailSideDrawer<Content: View>: View {
    let width: CGFloat
    let onClose: () -> Void
    @ViewBuilder var content: () -> Content

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var dragOffset: CGFloat = 0
    @State private var isClosing = false

    var body: some View {
        content()
            .environment(\.horizontalSizeClass, .compact)
            .environment(\.dockScrollMargin, 0)
            .frame(width: width)
            .frame(maxHeight: .infinity)
            .background {
                PisaTheme.canvas.ignoresSafeArea(.container, edges: .vertical)
            }
            .shadow(color: .black.opacity(0.20), radius: 18, x: -5)
            .offset(x: dragOffset)
            .gesture(DetailDrawerPan(
                onChanged: { dragOffset = min(width, max(0, $0)) },
                onEnded: finishDrag,
                onCancelled: resetDrag
            ))
            .accessibilityIdentifier("detail.drawer")
            .accessibilityAddTraits(.isModal)
            .accessibilityAction(.escape, close)
    }

    private func finishDrag(distance: CGFloat, velocity: CGFloat) {
        let projected = distance + velocity * 0.18
        if distance > 24 && (distance > width * 0.30 || projected > width * 0.55) {
            close()
        } else {
            resetDrag()
        }
    }

    private func close() {
        guard !isClosing else { return }
        isClosing = true
        onClose()
    }

    private func resetDrag() {
        guard !isClosing else { return }
        withAnimation(reduceMotion ? nil : .spring(response: 0.32, dampingFraction: 0.86)) {
            dragOffset = 0
        }
    }
}

/// 只在向右横拖时识别，成功识别后取消按钮触摸，纵向滚动继续由列表处理。
private struct DetailDrawerPan: UIGestureRecognizerRepresentable {
    let onChanged: (CGFloat) -> Void
    let onEnded: (CGFloat, CGFloat) -> Void
    let onCancelled: () -> Void

    func makeCoordinator(converter: CoordinateSpaceConverter) -> Coordinator {
        Coordinator()
    }

    func makeUIGestureRecognizer(context: Context) -> UIPanGestureRecognizer {
        let recognizer = UIPanGestureRecognizer()
        recognizer.maximumNumberOfTouches = 1
        recognizer.cancelsTouchesInView = true
        recognizer.delegate = context.coordinator
        return recognizer
    }

    func handleUIGestureRecognizerAction(_ recognizer: UIPanGestureRecognizer, context: Context) {
        let window = recognizer.view?.window
        let distance = recognizer.translation(in: window).x
        switch recognizer.state {
        case .began, .changed:
            onChanged(distance)
        case .ended:
            onEnded(distance, recognizer.velocity(in: window).x)
        case .cancelled, .failed:
            onCancelled()
        default:
            break
        }
    }

    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
            guard let pan = gestureRecognizer as? UIPanGestureRecognizer else { return false }
            let velocity = pan.velocity(in: pan.view?.window)
            return velocity.x > abs(velocity.y) * 1.15
        }

        func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldBeRequiredToFailBy other: UIGestureRecognizer) -> Bool {
            guard let scrollView = other.view as? UIScrollView else { return false }
            return other === scrollView.panGestureRecognizer
        }
    }
}

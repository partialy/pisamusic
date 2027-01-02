import SwiftUI
import UIKit

/// 基于 `UIScrollView` + `UIImageView` 的可缩放图片视图：
/// - 双指缩放 1.0x~4.0x，内容始终居中；
/// - 双击在锚点处平滑放大至 2.5x 或还原至 1.0x；
/// - 单击回调关闭（与双击互斥）；
/// - 仅在未放大且竖直向下拖动占主导时触发下拉关闭回调，不干扰外层 `TabView(.page)` 横滑翻页。
struct PisaZoomableImageView: UIViewRepresentable {
    let image: UIImage
    let resetToken: Int
    let allowsPullDown: Bool
    var onSingleTap: (() -> Void)?
    var onPullChanged: ((CGFloat) -> Void)?
    var onPullEnded: ((CGFloat, CGFloat) -> Void)?

    func makeCoordinator() -> Coordinator {
        Coordinator(parent: self)
    }

    func makeUIView(context: Context) -> ZoomableScrollContainerView {
        let view = ZoomableScrollContainerView()
        view.delegate = context.coordinator
        view.showsHorizontalScrollIndicator = false
        view.showsVerticalScrollIndicator = false
        view.bouncesZoom = true
        view.decelerationRate = .fast
        view.minimumZoomScale = 1.0
        view.maximumZoomScale = 4.0
        view.contentInsetAdjustmentBehavior = .never
        view.backgroundColor = .clear

        let imageView = view.imageView
        imageView.contentMode = .scaleAspectFit
        imageView.image = image
        imageView.isUserInteractionEnabled = true

        let doubleTap = UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.handleDoubleTap(_:)))
        doubleTap.numberOfTapsRequired = 2
        view.addGestureRecognizer(doubleTap)

        let singleTap = UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.handleSingleTap))
        singleTap.numberOfTapsRequired = 1
        singleTap.require(toFail: doubleTap)
        view.addGestureRecognizer(singleTap)

        let pullPan = UIPanGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.handlePullPan(_:)))
        pullPan.delegate = context.coordinator
        view.addGestureRecognizer(pullPan)
        context.coordinator.pullPan = pullPan
        context.coordinator.lastResetToken = resetToken

        return view
    }

    func updateUIView(_ uiView: ZoomableScrollContainerView, context: Context) {
        context.coordinator.parent = self
        if uiView.imageView.image !== image {
            uiView.imageView.image = image
            uiView.setZoomScale(1.0, animated: false)
            uiView.resetLayoutIfNeeded()
        }
        if context.coordinator.lastResetToken != resetToken {
            context.coordinator.lastResetToken = resetToken
            if uiView.zoomScale > 1.001 {
                uiView.setZoomScale(1.0, animated: false)
            }
            uiView.centerImage()
        }
        context.coordinator.pullPan?.isEnabled = allowsPullDown
    }

    final class ZoomableScrollContainerView: UIScrollView {
        let imageView = UIImageView()
        private var lastBoundsSize: CGSize = .zero

        override init(frame: CGRect) {
            super.init(frame: frame)
            addSubview(imageView)
        }

        @available(*, unavailable)
        required init?(coder: NSCoder) {
            fatalError("init(coder:) has not been implemented")
        }

        override func layoutSubviews() {
            super.layoutSubviews()
            guard bounds.size.width > 0, bounds.size.height > 0 else { return }
            if bounds.size != lastBoundsSize {
                lastBoundsSize = bounds.size
                updateBaseImageFrame()
            } else {
                centerImage()
            }
        }

        func resetLayoutIfNeeded() {
            lastBoundsSize = .zero
            setNeedsLayout()
            layoutIfNeeded()
        }

        func updateBaseImageFrame() {
            guard let img = imageView.image,
                  img.size.width > 0, img.size.height > 0,
                  bounds.width > 0, bounds.height > 0 else { return }
            let scale = min(bounds.width / img.size.width, bounds.height / img.size.height)
            let targetSize = CGSize(width: img.size.width * scale, height: img.size.height * scale)
            zoomScale = 1.0
            imageView.frame = CGRect(origin: .zero, size: targetSize)
            contentSize = targetSize
            centerImage()
        }

        func centerImage() {
            let boundsSize = bounds.size
            var frameToCenter = imageView.frame
            if frameToCenter.size.width < boundsSize.width {
                frameToCenter.origin.x = (boundsSize.width - frameToCenter.size.width) * 0.5
            } else {
                frameToCenter.origin.x = 0
            }
            if frameToCenter.size.height < boundsSize.height {
                frameToCenter.origin.y = (boundsSize.height - frameToCenter.size.height) * 0.5
            } else {
                frameToCenter.origin.y = 0
            }
            imageView.frame = frameToCenter
        }
    }

    final class Coordinator: NSObject, UIScrollViewDelegate, UIGestureRecognizerDelegate {
        var parent: PisaZoomableImageView
        var lastResetToken: Int = 0
        weak var pullPan: UIPanGestureRecognizer?

        init(parent: PisaZoomableImageView) {
            self.parent = parent
        }

        func viewForZooming(in scrollView: UIScrollView) -> UIView? {
            (scrollView as? ZoomableScrollContainerView)?.imageView
        }

        func scrollViewDidZoom(_ scrollView: UIScrollView) {
            (scrollView as? ZoomableScrollContainerView)?.centerImage()
        }

        @objc func handleSingleTap() {
            parent.onSingleTap?()
        }

        @objc func handleDoubleTap(_ gesture: UITapGestureRecognizer) {
            guard let scrollView = gesture.view as? ZoomableScrollContainerView else { return }
            if scrollView.zoomScale > 1.15 {
                scrollView.setZoomScale(1.0, animated: true)
            } else {
                let targetScale: CGFloat = 2.5
                let point = gesture.location(in: scrollView.imageView)
                let size = CGSize(
                    width: scrollView.bounds.width / targetScale,
                    height: scrollView.bounds.height / targetScale
                )
                let origin = CGPoint(
                    x: point.x - size.width * 0.5,
                    y: point.y - size.height * 0.5
                )
                scrollView.zoom(to: CGRect(origin: origin, size: size), animated: true)
            }
        }

        @objc func handlePullPan(_ gesture: UIPanGestureRecognizer) {
            guard let view = gesture.view else { return }
            let translationY = max(0, gesture.translation(in: view).y)
            switch gesture.state {
            case .began, .changed:
                parent.onPullChanged?(translationY)
            case .ended, .cancelled, .failed:
                let velocityY = gesture.velocity(in: view).y
                parent.onPullEnded?(translationY, velocityY)
            default:
                break
            }
        }

        func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
            guard gestureRecognizer === pullPan,
                  parent.allowsPullDown,
                  let pan = gestureRecognizer as? UIPanGestureRecognizer,
                  let scrollView = pan.view as? ZoomableScrollContainerView else {
                return true
            }
            guard scrollView.zoomScale <= 1.01 else { return false }
            let velocity = pan.velocity(in: scrollView)
            return velocity.y > 0 && abs(velocity.y) > abs(velocity.x) * 1.35
        }
    }
}

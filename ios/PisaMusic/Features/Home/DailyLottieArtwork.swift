import SwiftUI
import Lottie

/// 使用安卓的 800×250 原始 Lottie 卡片，保持右侧品牌图案完整。
struct DailyLottieArtwork: View {
    let asset: String
    let resourceName: String
    let isPlaying: Bool

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    private let compositionAspectRatio: CGFloat = 800.0 / 250.0

    var body: some View {
        GeometryReader { proxy in
            let height = proxy.size.height
            let artworkWidth = height * compositionAspectRatio
            let expandsBackground = proxy.size.width > artworkWidth

            ZStack(alignment: .trailing) {
                if expandsBackground {
                    // 宽卡片延展静态底图，动画按高度等比绘制，保留完整唱片。
                    Image(asset)
                        .resizable()
                        .scaledToFill()
                        .frame(width: proxy.size.width, height: height, alignment: .trailing)
                        .clipped()
                }

                ZStack {
                    Image(asset)
                        .resizable()
                        .scaledToFit()

                    if !reduceMotion {
                        DailyLottiePlayer(resourceName: resourceName, isPlaying: isPlaying)
                            .frame(width: artworkWidth, height: height)
                    }
                }
                .frame(width: artworkWidth, height: height)
                .mask {
                    if expandsBackground {
                        LinearGradient(
                            stops: [
                                .init(color: .clear, location: 0),
                                .init(color: .black, location: 0.16),
                                .init(color: .black, location: 1)
                            ],
                            startPoint: .leading, endPoint: .trailing
                        )
                    } else {
                        Rectangle()
                    }
                }
            }
            .frame(width: proxy.size.width, height: height, alignment: .trailing)
            .clipped()
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

/// 原生 Lottie 视图只在资源或播放状态变化时更新，避免 SwiftUI 刷新重启动画。
private struct DailyLottiePlayer: UIViewRepresentable {
    let resourceName: String
    let isPlaying: Bool

    final class Coordinator {
        var resourceName: String?
    }

    func makeCoordinator() -> Coordinator {
        Coordinator()
    }

    func makeUIView(context: Context) -> LottieAnimationView {
        let view = LottieAnimationView()
        view.contentMode = .scaleAspectFit
        view.loopMode = .loop
        view.backgroundBehavior = .pauseAndRestore
        view.isUserInteractionEnabled = false
        view.accessibilityElementsHidden = true
        return view
    }

    func sizeThatFits(_ proposal: ProposedViewSize, uiView: LottieAnimationView, context: Context) -> CGSize? {
        guard let width = proposal.width, let height = proposal.height else { return nil }
        return CGSize(width: width, height: height)
    }

    func updateUIView(_ view: LottieAnimationView, context: Context) {
        if context.coordinator.resourceName != resourceName {
            context.coordinator.resourceName = resourceName
            view.animation = LottieAnimation.named(resourceName, bundle: .main)
            view.currentProgress = 0
        }

        guard view.animation != nil else { return }
        if isPlaying {
            if !view.isAnimationPlaying { view.play() }
        } else if view.isAnimationPlaying {
            view.pause()
        }
    }

    static func dismantleUIView(_ view: LottieAnimationView, coordinator: Coordinator) {
        view.pause()
    }
}

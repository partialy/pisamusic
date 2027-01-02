import SwiftUI
import UIKit

/// iPad 播放页整块随手指位移，封面、歌词、播控始终使用完整布局。
struct TabletPlayerSlideOverlay: View {
    let destination: CGRect
    let safeArea: EdgeInsets

    @Environment(PlayerPresentationCoordinator.self) private var presentation
    @State private var stableLayout: TabletPlayerWindowLayout?

    var body: some View {
        let window = TabletPlayerWindowLayout(size: destination.size, safeArea: safeArea)
        // 入场时安全区的动态重叠不参与内部布局；窗口旋转或缩放时仍重新适配。
        let layout = stableLayout?.size == window.size ? stableLayout ?? window : window
        ZStack(alignment: .topLeading) {
            if presentation.isActive {
                TabletPlayerSlideHost(layout: layout)
                    .defersSystemGestures(on: .top)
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
}

private struct TabletPlayerWindowLayout: Equatable {
    let size: CGSize
    let safeArea: EdgeInsets
}

private struct TabletPlayerSlideHost: UIViewControllerRepresentable {
    let layout: TabletPlayerWindowLayout
    @Environment(PlayerPresentationCoordinator.self) private var presentation
    @Environment(PlaybackStore.self) private var playback
    @Environment(LibraryPlaylistStore.self) private var playlists: LibraryPlaylistStore?
    @Environment(\.bootstrapStore) private var bootstrapStore
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase

    private var settings: TabletPlayerHostedContent.Settings {
        .init(layout: layout, dynamicTypeSize: dynamicTypeSize, reduceMotion: reduceMotion, scenePhase: scenePhase,
              playlists: playlists, bootstrapStore: bootstrapStore)
    }

    func makeUIViewController(context: Context) -> TabletPlayerSlideController {
        TabletPlayerSlideController(settings: settings, presentation: presentation, playback: playback)
    }

    func updateUIViewController(_ controller: TabletPlayerSlideController, context: Context) {
        controller.update(settings: settings)
    }

    static func dismantleUIViewController(_ controller: TabletPlayerSlideController, coordinator: ()) {
        controller.detach()
    }
}

private struct TabletPlayerHostedContent: View {
    struct Settings: Equatable {
        let layout: TabletPlayerWindowLayout
        let dynamicTypeSize: DynamicTypeSize
        let reduceMotion: Bool
        let scenePhase: ScenePhase
        let playlists: LibraryPlaylistStore?
        let bootstrapStore: AppBootstrapStore?

        static func == (lhs: Self, rhs: Self) -> Bool {
            lhs.layout == rhs.layout && lhs.dynamicTypeSize == rhs.dynamicTypeSize &&
            lhs.reduceMotion == rhs.reduceMotion && lhs.scenePhase == rhs.scenePhase &&
            lhs.playlists === rhs.playlists && lhs.bootstrapStore === rhs.bootstrapStore
        }
    }

    let settings: Settings
    let presentation: PlayerPresentationCoordinator
    let playback: PlaybackStore

    var body: some View {
        NowPlayingView(
            safeArea: settings.layout.safeArea,
            viewportSize: settings.layout.size,
            close: { presentation.dismiss(reduceMotion: settings.reduceMotion) }
        )
        .transaction { transaction in
            if presentation.isTransitioning {
                transaction.animation = nil
                transaction.disablesAnimations = true
            }
        }
        .frame(width: settings.layout.size.width, height: settings.layout.size.height)
        .coordinateSpace(name: PlayerPresentationHostCoordinateSpace.name)
        .environment(presentation)
        .environment(playback)
        .environment(settings.playlists)
        .environment(\.bootstrapStore, settings.bootstrapStore)
        .environment(\.dynamicTypeSize, settings.dynamicTypeSize)
        .environment(\.scenePhase, settings.scenePhase)
    }
}

/// 只改宿主图层位移，转场进度不进入 SwiftUI 播放页的布局。
private final class TabletPlayerSlideController: UIViewController, TabletPlayerSlideRendering, UIGestureRecognizerDelegate {
    private let presentation: PlayerPresentationCoordinator
    private let host: UIHostingController<TabletPlayerHostedContent>
    private let dimmer = UIView()
    private var attached = false
    private var progress = 0.0
    private var touchStart: CGPoint?
    private var dragAnchorY: CGFloat = 0
    private var dragStartProgress = 1.0

    var maximumFrameRate: Int? { viewIfLoaded?.window?.screen.maximumFramesPerSecond }

    init(settings: TabletPlayerHostedContent.Settings, presentation: PlayerPresentationCoordinator, playback: PlaybackStore) {
        self.presentation = presentation
        host = UIHostingController(rootView: .init(settings: settings, presentation: presentation, playback: playback))
        host.safeAreaRegions = []
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder: NSCoder) { nil }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .clear
        view.clipsToBounds = true
        dimmer.backgroundColor = .black
        dimmer.isUserInteractionEnabled = false
        dimmer.layer.opacity = 0
        view.addSubview(dimmer)

        addChild(host)
        let playerView = host.view!
        playerView.backgroundColor = .clear
        playerView.layer.cornerCurve = .continuous
        playerView.layer.maskedCorners = [.layerMinXMinYCorner, .layerMaxXMinYCorner]
        view.addSubview(playerView)
        host.didMove(toParent: self)

        let pan = UIPanGestureRecognizer(target: self, action: #selector(handlePan(_:)))
        pan.maximumNumberOfTouches = 1
        pan.delegate = self
        view.addGestureRecognizer(pan)
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        dimmer.frame = view.bounds
        host.view.bounds = CGRect(origin: .zero, size: view.bounds.size)
        host.view.center = CGPoint(x: view.bounds.midX, y: view.bounds.midY)
        movePlayer(to: progress)
        attachIfReady()
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        attachIfReady()
    }

    private func attachIfReady() {
        guard !attached, view.window != nil, view.bounds.height > 0 else { return }
        attached = true
        presentation.attachSlideRenderer(self)
    }

    func detach() {
        presentation.detachSlideRenderer(self)
        attached = false
    }

    func update(settings: TabletPlayerHostedContent.Settings) {
        guard host.rootView.settings != settings else { return }
        host.rootView = .init(settings: settings, presentation: presentation, playback: host.rootView.playback)
    }

    func movePlayer(to progress: Double) {
        self.progress = progress
        guard isViewLoaded else { return }
        let offset = view.bounds.height * CGFloat(1 - progress)
        let radius = min(24, offset)
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        if host.view.transform.ty != offset {
            host.view.transform = CGAffineTransform(translationX: 0, y: offset)
        }
        let layer = host.view.layer
        if layer.cornerRadius != radius {
            layer.cornerRadius = radius
            layer.masksToBounds = radius > 0
        }
        dimmer.layer.opacity = Float(0.2 * progress)
        CATransaction.commit()
    }

    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        let point = touch.location(in: view)
        guard host.view.bounds.contains(host.view.convert(point, from: view)) else { return false }
        touchStart = point
        return true
    }

    func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
        guard let touchStart else { return false }
        let location = gestureRecognizer.location(in: view)
        return presentation.canBeginDismiss(
            at: host.view.convert(touchStart, from: view),
            translation: CGSize(width: location.x - touchStart.x, height: location.y - touchStart.y))
    }

    func gestureRecognizer(
        _ gestureRecognizer: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith otherGestureRecognizer: UIGestureRecognizer
    ) -> Bool { true }

    @objc private func handlePan(_ gesture: UIPanGestureRecognizer) {
        let y = gesture.location(in: view).y
        let travel = view.bounds.height
        switch gesture.state {
        case .began:
            dragAnchorY = touchStart?.y ?? y
            dragStartProgress = presentation.progress
            presentation.beginInteractiveDrag(fromInterrupt: presentation.isTransitioning)
            fallthrough
        case .changed, .ended:
            guard presentation.isDragging else { return }
            let delta = y - dragAnchorY
            let progress = PlayerJellySpringMath.progressFromFingerDrag(
                startProgress: dragStartProgress, dragDeltaY: delta, travelDistance: travel)
            if (progress <= 0 && delta > 0) || (progress >= 1 && delta < 0) {
                dragAnchorY = y
                dragStartProgress = progress
            }
            presentation.updateInteractiveDrag(progress: progress)
            if gesture.state == .ended { finishDrag(velocity: gesture.velocity(in: view).y, travel: travel) }
        case .cancelled, .failed:
            if presentation.isDragging { finishDrag(velocity: 0, travel: travel) }
        default: break
        }
    }

    private func finishDrag(velocity: CGFloat, travel: CGFloat) {
        presentation.finishInteractiveDrag(
            velocityY: velocity, travelDistance: travel, reduceMotion: host.rootView.settings.reduceMotion)
    }
}

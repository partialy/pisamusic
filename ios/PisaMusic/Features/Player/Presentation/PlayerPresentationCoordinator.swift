import Observation
import QuartzCore
import SwiftUI

/// 窗口级播放器展示状态与 60/120Hz CADisplayLink 过渡驱动器。
@Observable
@MainActor
final class PlayerPresentationCoordinator {
    enum Style {
        case jelly, slide
    }

    private(set) var style: Style
    private(set) var isActive = false
    private(set) var progress: Double = 0
    private(set) var isTransitioning = false
    private(set) var isSpringRunning = false
    private(set) var isDragging = false
    private(set) var inertiaSnapshot = PlayerMorphInertia.Snapshot()
    private(set) var activeInitialPressScale: CGFloat = 1.0
    private var pendingMoreAction: PlayerMoreAction?

    var anchorGeometry: PlayerAnchorGeometry? = nil
    var targetGeometry: PlayerTargetGeometry? = nil

    // 滚动视口按触摸起点隔离；滑条和横滑切歌接管后保持独占。
    var isSliderInteracting = false
    var isLyricsScrolling = false
    var lyricsInteractionFrame: CGRect?
    var queueInteractionFrame: CGRect?
    var isGalleryDragging = false
    var isTitleSwiping = false
    var isQueuePanelPresented = false

    var hidesMiniPlayer: Bool { style == .jelly && (isActive || isTransitioning) }
    var isFullyExpanded: Bool { isActive && !isTransitioning && !isSpringRunning && !isDragging && progress >= 0.999 }

    @ObservationIgnored private let inertia = PlayerMorphInertia()
    @ObservationIgnored private var displayLink: CADisplayLink? = nil
    @ObservationIgnored private var linkTarget: DisplayLinkProxy? = nil
    @ObservationIgnored private var springStartValue: Double = 0
    @ObservationIgnored private var springTarget: Double = 1
    @ObservationIgnored private var springInitVelocity: Double = 0
    @ObservationIgnored private var springStartTime: CFTimeInterval = 0
    @ObservationIgnored private var lastTickTime: CFTimeInterval = 0
    @ObservationIgnored private var springParams = PlayerJellySpringMath.expandSpring
    @ObservationIgnored private var progressVelocity: Double = 0
    @ObservationIgnored private var sessionToken: Int = 0
    @ObservationIgnored private var onSettled: (() -> Void)? = nil

    private let settlePositionEps: Double = 0.0012
    private let settleVelocityEps: Double = 0.015
    private let dockPositionEps: Double = 0.0005
    private let maxSpringDuration: Double = 1.35
    private let slideSpring = PlayerJellySpringMath.JellySpringParams(stiffness: 360, dampingRatio: 1)

    init(style: Style = .jelly) {
        self.style = style
    }

    func configure(style newStyle: Style) {
        guard style != newStyle else { return }
        dismiss(reduceMotion: true)
        style = newStyle
        anchorGeometry = nil
        targetGeometry = nil
    }

    private final class DisplayLinkProxy: NSObject {
        weak var owner: PlayerPresentationCoordinator?
        init(owner: PlayerPresentationCoordinator) {
            self.owner = owner
        }
        @objc func tick(_ link: CADisplayLink) {
            MainActor.assumeIsolated {
                owner?.handleDisplayLinkTick(timestamp: link.timestamp)
            }
        }
    }

    func present(pressScale: CGFloat = 1.0, reduceMotion: Bool = false, moreAction: PlayerMoreAction? = nil) {
        sessionToken += 1
        let wasIdle = !isActive && !isTransitioning
        if wasIdle {
            pendingMoreAction = moreAction
            isQueuePanelPresented = false
            queueInteractionFrame = nil
            targetGeometry = nil
            progress = 0
            progressVelocity = 0
            inertia.reset(progress: 0)
            inertiaSnapshot = PlayerMorphInertia.Snapshot(bottomProgress: 0)
        }
        activeInitialPressScale = min(1.0, max(0.90, pressScale))
        isActive = true

        if reduceMotion {
            stopDisplayLink()
            isDragging = false
            isSpringRunning = false
            isTransitioning = false
            progress = 1
            progressVelocity = 0
            inertia.reset(progress: 1)
            inertiaSnapshot = PlayerMorphInertia.Snapshot(bottomProgress: 1)
            return
        }

        isTransitioning = true
        isDragging = false
        startSpring(
            to: 1.0,
            initialVelocity: max(0, progressVelocity),
            params: style == .slide ? slideSpring : PlayerJellySpringMath.expandSpring
        ) { [weak self] in
            self?.isTransitioning = false
            self?.activeInitialPressScale = 1.0
        }
    }

    func takePendingMoreAction() -> PlayerMoreAction? {
        let action = pendingMoreAction
        pendingMoreAction = nil
        return action
    }

    func dismiss(reduceMotion: Bool = false) {
        guard isActive else { return }
        pendingMoreAction = nil
        sessionToken += 1
        activeInitialPressScale = 1.0

        if reduceMotion {
            stopDisplayLink()
            isDragging = false
            isSpringRunning = false
            isTransitioning = false
            progress = 0
            progressVelocity = 0
            isActive = false
            inertia.reset(progress: 0)
            inertiaSnapshot = PlayerMorphInertia.Snapshot(bottomProgress: 0)
            return
        }

        isTransitioning = true
        isDragging = false
        startSpring(
            to: 0.0,
            initialVelocity: min(0, progressVelocity),
            params: style == .slide ? slideSpring : PlayerJellySpringMath.collapseSpring
        ) { [weak self] in
            guard let self else { return }
            self.isTransitioning = false
            self.isActive = false
        }
    }

    func beginInteractiveDrag(fromInterrupt: Bool) {
        guard isActive else { return }
        sessionToken += 1
        onSettled = nil
        isSpringRunning = false
        isDragging = true
        isTransitioning = true
        activeInitialPressScale = 1.0
        if !fromInterrupt {
            progress = 1.0
            progressVelocity = 0
            inertia.reset(progress: 1.0)
        }
        if style == .jelly {
            lastTickTime = CACurrentMediaTime()
            inertiaSnapshot = inertia.step(targetProgress: progress, dtSec: 0.008)
            ensureDisplayLinkRunning()
        } else {
            stopDisplayLink()
        }
    }

    func updateInteractiveDrag(progress nextProgress: Double) {
        guard isDragging else { return }
        let clamped = min(1, max(0, nextProgress))
        progress = clamped
        progressVelocity = 0
        if style == .jelly {
            let dt = resolveDt(now: CACurrentMediaTime())
            inertiaSnapshot = inertia.step(targetProgress: clamped, dtSec: dt)
            ensureDisplayLinkRunning()
        }
    }

    func finishInteractiveDrag(velocityY: CGFloat, travelDistance: CGFloat, reduceMotion: Bool = false) {
        guard isDragging || isActive else { return }
        isDragging = false
        let target = PlayerJellySpringMath.decideReleaseTarget(
            progress: progress,
            velocityY: velocityY,
            travelDistance: travelDistance,
            dismissProgressThreshold: style == .slide ? 0.68 : 0.5
        )
        if reduceMotion {
            if target < 0.5 { dismiss(reduceMotion: true) } else { present(reduceMotion: true) }
            return
        }

        let initVel = PlayerJellySpringMath.velocityToProgressVelocity(
            velocityY: velocityY,
            travelDistance: travelDistance
        )
        if target < 0.5 {
            pendingMoreAction = nil
            if style == .jelly {
                let miniH = anchorGeometry?.containerRect.height ?? MiniPlayerLayout.compact.height
                inertia.triggerBottomTailImpulse(downwardVelocity: velocityY, miniHeight: miniH)
            }
        }

        isTransitioning = true
        startSpring(
            to: target,
            initialVelocity: initVel,
            params: style == .slide ? slideSpring : (target < 0.5 ? PlayerJellySpringMath.collapseSpring : PlayerJellySpringMath.restoreSpring)
        ) { [weak self] in
            guard let self else { return }
            self.isTransitioning = false
            if target < 0.5 {
                self.isActive = false
            }
        }
    }

    func cancelInteractiveDrag(reduceMotion: Bool = false) {
        finishInteractiveDrag(velocityY: 0, travelDistance: 500, reduceMotion: reduceMotion)
    }

    private func startSpring(
        to target: Double,
        initialVelocity: Double,
        params: PlayerJellySpringMath.JellySpringParams,
        completion: @escaping () -> Void
    ) {
        springStartValue = min(1, max(0, progress))
        springTarget = target
        if target == 0 {
            // 临界阻尼下，限制初速使收起进度单调趋向零。
            springInitVelocity = max(-sqrt(params.stiffness) * springStartValue, min(0, initialVelocity))
        } else {
            springInitVelocity = initialVelocity
        }
        onSettled = completion
        if target == 0 && springStartValue <= dockPositionEps {
            settleSpring()
            return
        }
        springParams = params
        springStartTime = CACurrentMediaTime()
        lastTickTime = springStartTime
        isSpringRunning = true
        if style == .jelly {
            inertiaSnapshot = inertia.step(targetProgress: springStartValue, dtSec: 0.008)
        }
        ensureDisplayLinkRunning()
    }

    private func ensureDisplayLinkRunning() {
        guard displayLink == nil else { return }
        let proxy = DisplayLinkProxy(owner: self)
        let link = CADisplayLink(target: proxy, selector: #selector(DisplayLinkProxy.tick(_:)))
        link.preferredFrameRateRange = CAFrameRateRange(minimum: 60, maximum: 120, preferred: 120)
        link.add(to: .main, forMode: .common)
        linkTarget = proxy
        displayLink = link
    }

    private func stopDisplayLink() {
        displayLink?.invalidate()
        displayLink = nil
        linkTarget = nil
    }

    private func resolveDt(now: CFTimeInterval) -> Double {
        let raw = lastTickTime > 0 ? max(0.001, now - lastTickTime) : 0.008
        lastTickTime = now
        return min(0.032, raw)
    }

    private func handleDisplayLinkTick(timestamp: CFTimeInterval) {
        if isDragging && !isSpringRunning {
            let dt = resolveDt(now: timestamp)
            inertiaSnapshot = inertia.step(targetProgress: progress, dtSec: dt)
            if inertia.isSettled(targetProgress: progress) {
                stopDisplayLink()
            }
            return
        }

        guard isSpringRunning else {
            stopDisplayLink()
            return
        }

        let elapsed = max(0, timestamp - springStartTime)
        let dt = resolveDt(now: timestamp)
        let state = PlayerJellySpringMath.sampleSpring(
            start: springStartValue,
            target: springTarget,
            initialVelocity: springInitVelocity,
            timeSec: elapsed,
            params: springParams
        )
        let clamped = min(1, max(0, state.value))
        progress = clamped
        progressVelocity = state.velocity
        if style == .jelly {
            inertiaSnapshot = inertia.step(targetProgress: clamped, dtSec: dt)
        }

        let settled: Bool
        if springTarget == 0 {
            settled = clamped <= dockPositionEps
        } else {
            let mainSettled = abs(clamped - springTarget) < settlePositionEps && abs(state.velocity) < settleVelocityEps
            settled = mainSettled && (style == .slide || inertia.isSettled(targetProgress: springTarget))
        }
        if settled || elapsed >= maxSpringDuration {
            settleSpring()
        }
    }

    private func settleSpring() {
        let callback = onSettled
        onSettled = nil
        isSpringRunning = false
        progress = springTarget
        progressVelocity = 0
        inertia.reset(progress: springTarget)
        inertiaSnapshot = PlayerMorphInertia.Snapshot(bottomProgress: springTarget)
        stopDisplayLink()
        callback?()
    }
}

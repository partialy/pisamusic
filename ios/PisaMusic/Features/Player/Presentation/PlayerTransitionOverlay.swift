import SwiftUI
import UIKit

/// 单组件双布局果冻弹簧连续形变覆盖层：
/// - 展开/拖拽/收起期间由本层独占可见性（真实迷你条同帧隐藏）；
/// - 共享封面、歌名和控件按高度比收拢到迷你播放器的布局；
/// - 顶边 100% 跟手，底边携带惯性滞后与快甩拖尾；任意中途按下即可打断并接管拖拽。
struct PlayerTransitionOverlay: View {
    let anchor: PlayerAnchorGeometry
    let destination: CGRect
    let safeArea: EdgeInsets

    @Environment(PlayerPresentationCoordinator.self) private var presentation
    @Environment(PlaybackStore.self) private var playback
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.isPhoneLayoutPreview) private var isPhoneLayoutPreview
    @AppStorage(NowPlayingView.lyricsPreferenceKey) private var lyricsExpanded = false
    @ScaledMetric(relativeTo: .subheadline) private var miniTitleFontSize: CGFloat = 15
    @ScaledMetric(relativeTo: .caption) private var miniArtistFontSize: CGFloat = 12

    @State private var dragStartProgress: Double = 1.0
    @State private var dragAnchorY: CGFloat = 0
    @GestureState private var isDismissGestureActive = false

    var body: some View {
        if presentation.isActive || presentation.isMorphing {
            let progress = presentation.progress
            let inertia = presentation.inertiaSnapshot
            let morphActive = presentation.isMorphing || presentation.isDragging || presentation.isSpringRunning || progress < 0.999
            let palette = CoverColorExtractor.palette(for: playback.currentTrack?.artwork ?? "DefaultTrackCover")
            let wide = PlayerTargetGeometry.usesWideLayout(in: destination.size, dynamicType: dynamicTypeSize)
            let panelExpanded = lyricsExpanded || presentation.isQueuePanelPresented
            let layout: PlayerTargetGeometry.Layout = wide ? .wide(panelExpanded: panelExpanded) : (panelExpanded ? .compactPanel : .cover)
            let target = PlayerTargetGeometry.estimated(
                in: destination,
                safeArea: safeArea,
                layout: layout
            ).resolving(presentation.targetGeometry)

            let controlsSize = CGSize(width: anchor.controlsRect.width, height: anchor.controlsRect.height)
            let controlsRightInset = max(0, anchor.containerRect.maxX - anchor.controlsRect.maxX)
            let controlsTopLocalY = anchor.controlsRect.minY - anchor.containerRect.minY

            let wideDevice = !isPhoneLayoutPreview && (UIDevice.current.userInterfaceIdiom == .pad || horizontalSizeClass == .regular)
            let screenCornerRadius: CGFloat = wideDevice ? 24 : 44

            let frame = PlayerJellySpringMath.evaluateMorphFrame(
                progress: progress,
                fullRect: destination,
                miniRect: anchor.containerRect,
                screenCornerRadius: screenCornerRadius,
                miniCornerRadius: anchor.cornerRadius,
                playerCoverRect: target.coverRect,
                miniCoverRect: anchor.coverRect,
                playerCoverRadius: target.coverCornerRadius,
                miniCoverRadius: anchor.coverCornerRadius,
                initialPressScale: presentation.activeInitialPressScale,
                playerTitleRect: target.titleRect,
                miniTitleRect: anchor.titleRect,
                playerTitleFontSize: target.titleFontSize,
                miniTitleFontSize: min(23, miniTitleFontSize),
                controlsSize: controlsSize,
                controlsRightInset: controlsRightInset,
                controlsTopLocalY: controlsTopLocalY,
                controlsGapToTitle: anchor.layout.sectionSpacing,
                bottomProgress: inertia.bottomProgress,
                bottomTail: inertia.bottomTail,
                widthBreathScale: inertia.widthBreathScale,
                coverInertiaOffsetY: inertia.coverOffsetY,
                titleInertiaOffsetY: inertia.titleOffsetY
            )

            ZStack(alignment: .topLeading) {
                // 底层动态遮罩随进度淡出，露出下层滚动内容与原生底栏。
                Color.black
                    .opacity(0.40 * progress)
                    .ignoresSafeArea()
                    .allowsHitTesting(false)

                // 单一裁剪形变卡片。
                ZStack(alignment: .topLeading) {
                    // 1. 类 AM 流光底盘与完整播放页。
                    NowPlayingView(
                        safeArea: safeArea,
                        morphFrame: morphActive ? frame : nil,
                        dismissDragGesture: AnyGesture(interactiveDismissGesture(allowsContentDrag: true)),
                        close: { presentation.dismiss(reduceMotion: reduceMotion) }
                    )
                    .frame(width: destination.width, height: destination.height)
                    .offset(x: -frame.cardBounds.minX, y: -frame.cardBounds.minY)
                    .opacity(frame.playerBackgroundAlpha)

                    // 2. 迷你条液态玻璃表面层（仅在收拢尾段混合接棒，消除双层灰白）。
                    if morphActive && frame.surfaceBlend > 0.005 {
                        RoundedRectangle(cornerRadius: frame.cardCornerRadius, style: .continuous)
                            .fill(palette.base.opacity(0.28 * frame.surfaceBlend * (1 - frame.surfaceBlend)))
                            .overlay {
                                Color.clear
                                    .nativeGlassSurface(
                                        in: RoundedRectangle(cornerRadius: frame.cardCornerRadius, style: .continuous),
                                        fallbackFill: PisaTheme.canvas.opacity(0.72)
                                    )
                                    .opacity(frame.surfaceBlend)
                            }
                            .frame(width: frame.cardBounds.width, height: frame.cardBounds.height)
                            .allowsHitTesting(false)
                    }

                    // 3. 左右按钮组从各自的迷你条落点滑入。
                    if morphActive && frame.controlsAlpha > 0.01 {
                        let controlsX = frame.cardBounds.width - controlsRightInset - controlsSize.width + frame.controlsOffsetX
                        let controlsY = frame.controlsTopY - frame.cardBounds.minY
                        miniControlsGhost(anchor.layout.trailingControls, blend: frame.surfaceBlend)
                            .frame(width: controlsSize.width, height: controlsSize.height)
                            .scaleEffect(frame.controlsScale, anchor: .trailing)
                            .position(x: controlsX + controlsSize.width * 0.5, y: controlsY + controlsSize.height * 0.5)
                            .opacity(frame.controlsAlpha)
                            .allowsHitTesting(false)

                        if anchor.layout == .tablet {
                            let leading = anchor.layout.leadingControls
                            let width = anchor.layout.controlsWidth(leading)
                            let inset = anchor.coverRect.minX - anchor.containerRect.minX - width - anchor.layout.sectionSpacing
                            miniControlsGhost(leading, blend: frame.surfaceBlend)
                                .scaleEffect(frame.controlsScale, anchor: .leading)
                                .position(
                                    x: inset + width * 0.5 - frame.controlsOffsetX,
                                    y: controlsY + controlsSize.height * 0.5
                                )
                                .opacity(frame.controlsAlpha)
                                .allowsHitTesting(false)
                        }
                    }

                    // 4. 共享封面层（形变期独占显示权，杜绝重影）。
                    if morphActive && frame.hasSharedCover, let cb = frame.coverBounds {
                        Image(playback.currentTrack?.artwork ?? "DefaultTrackCover")
                            .resizable()
                            .scaledToFill()
                            .frame(width: cb.width, height: cb.height)
                            .clipShape(RoundedRectangle(cornerRadius: frame.coverCornerRadius, style: .continuous))
                            .shadow(color: .black.opacity(0.32 * progress), radius: 18 * progress, y: 10 * progress)
                            .position(
                                x: cb.midX - frame.cardBounds.minX,
                                y: cb.midY - frame.cardBounds.minY
                            )
                            .allowsHitTesting(false)
                    }

                    // 5. 共享歌名，歌手按迷你条布局渐显。
                    if morphActive && frame.hasSharedTitle {
                        let titleText = playback.currentTrack?.title ?? "暂无播放"
                        let artistText = playback.currentTrack?.artist ?? ""
                        let baseFontSize = target.titleFontSize
                        let localX = frame.titleLeft - frame.cardBounds.minX
                        let localY = frame.titleCenterY - frame.cardBounds.minY
                        let titleWidth = max(1, frame.availableTitleWidth)
                        let artistColor = Color.white.opacity(0.72).mix(with: PisaTheme.secondary, by: frame.surfaceBlend)
                        let artistFontSize = min(17, miniArtistFontSize)

                        HStack(spacing: 0) {
                            Text(titleText)
                                .font(.system(size: baseFontSize * frame.titleScale, weight: frame.surfaceBlend > 0.5 ? .semibold : .bold))
                                .foregroundStyle(Color.white.mix(with: PisaTheme.text, by: frame.surfaceBlend))
                                .lineLimit(1)
                                .layoutPriority(1)

                            if anchor.layout == .compact && !artistText.isEmpty && frame.artistSuffixAlpha > 0.01 {
                                Text(" - \(artistText)")
                                    .font(.system(size: artistFontSize))
                                    .foregroundStyle(artistColor)
                                    .opacity(frame.artistSuffixAlpha)
                                    .lineLimit(1)
                            }
                        }
                        .frame(width: titleWidth, alignment: .leading)
                        .clipped()
                        .overlay(alignment: .topLeading) {
                            if anchor.layout == .tablet && !artistText.isEmpty && frame.artistSuffixAlpha > 0.01 {
                                Text(artistText)
                                    .font(.system(size: artistFontSize))
                                    .foregroundStyle(artistColor)
                                    .lineLimit(1)
                                    .frame(width: titleWidth, alignment: .leading)
                                    .opacity(frame.artistSuffixAlpha)
                                    .offset(y: anchor.titleRect.height + 2)
                            }
                        }
                        .position(x: localX + titleWidth * 0.5, y: localY)
                        .allowsHitTesting(false)
                    }
                }
                .frame(width: frame.cardBounds.width, height: frame.cardBounds.height, alignment: .topLeading)
                .clipShape(RoundedRectangle(cornerRadius: frame.cardCornerRadius, style: .continuous))
                .scaleEffect(frame.pressLiftScale)
                .position(x: frame.cardBounds.midX, y: frame.cardBounds.midY)
                .shadow(
                    color: .black.opacity(0.28 * (1 - progress * 0.4) * (1 - frame.surfaceBlend)),
                    radius: 20 * (1 - progress * 0.5),
                    y: 8 * (1 - progress * 0.5)
                )
            }
            .frame(width: destination.width, height: destination.height, alignment: .topLeading)
            .contentShape(Rectangle())
            .simultaneousGesture(interactiveDismissGesture(allowsContentDrag: wide || !panelExpanded))
            .defersSystemGestures(on: .top)
            .onChange(of: isDismissGestureActive) { _, active in
                guard !active, presentation.isDragging else { return }
                // 形变过程中手势可能被系统取消，仍需将卡片交给弹簧收尾。
                Task { @MainActor in
                    await Task.yield()
                    guard !isDismissGestureActive, presentation.isDragging else { return }
                    finishDismissDrag(velocityY: 0)
                }
            }
        }
    }

    private func miniControlsGhost(_ items: [MiniPlayerControl], blend: Double) -> some View {
        HStack(spacing: anchor.layout.controlSpacing) {
            ForEach(items, id: \.self) { control in
                control.icon(in: playback, layout: anchor.layout)
                    .foregroundStyle(control.tint(
                        in: playback,
                        primary: Color.white.mix(with: PisaTheme.text, by: blend),
                        secondary: Color.white.opacity(0.72).mix(with: PisaTheme.secondary, by: blend),
                        disabled: Color.white.opacity(0.42).mix(with: PisaTheme.tertiary, by: blend)
                    ))
                    .frame(width: MiniPlayerLayout.buttonSize, height: MiniPlayerLayout.buttonSize)
            }
        }
        .accessibilityHidden(true)
    }

    private func interactiveDismissGesture(allowsContentDrag: Bool) -> some Gesture<DragGesture.Value> {
        DragGesture(minimumDistance: 8, coordinateSpace: .named(PlayerPresentationHostCoordinateSpace.name))
            .updating($isDismissGestureActive) { _, active, _ in
                active = true
            }
            .onChanged { value in
                let blocked = presentation.isSliderInteracting
                    || presentation.isLyricsScrolling
                    || presentation.isGalleryDragging
                    || presentation.isTitleSwiping
                    || presentation.lyricsInteractionFrame?.contains(value.startLocation) == true
                    || presentation.transportInteractionFrame?.contains(value.startLocation) == true
                    || (presentation.isQueuePanelPresented && presentation.queueInteractionFrame?.contains(value.startLocation) == true)
                if !presentation.isDragging {
                    // 展开/回弹/收起途中随时按下即可冻结并接管。
                    if presentation.isSpringRunning || presentation.isMorphing {
                        guard presentation.progress > 0.02 else { return }
                        dragStartProgress = presentation.progress
                        dragAnchorY = value.startLocation.y
                        presentation.beginInteractiveDrag(fromInterrupt: true)
                    } else if allowsContentDrag && !blocked && value.translation.height > 6
                        && value.translation.height > abs(value.translation.width) * 1.25 {
                        dragStartProgress = presentation.progress
                        dragAnchorY = value.startLocation.y
                        presentation.beginInteractiveDrag(fromInterrupt: false)
                    } else {
                        return
                    }
                }

                let delta = value.location.y - dragAnchorY
                let nextProgress = PlayerJellySpringMath.progressFromFingerDrag(
                    startProgress: dragStartProgress,
                    dragDeltaY: delta,
                    travelDistance: dismissTravelDistance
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
                    travelDistance: dismissTravelDistance
                ))
                finishDismissDrag(velocityY: value.velocity.height)
            }
    }

    private var dismissTravelDistance: CGFloat {
        PlayerJellySpringMath.computeTravelDistance(
            fullTop: destination.minY,
            miniTop: anchor.containerRect.minY,
            containerHeight: destination.height
        )
    }

    private func finishDismissDrag(velocityY: CGFloat) {
        presentation.finishInteractiveDrag(velocityY: velocityY, travelDistance: dismissTravelDistance, reduceMotion: reduceMotion)
    }
}

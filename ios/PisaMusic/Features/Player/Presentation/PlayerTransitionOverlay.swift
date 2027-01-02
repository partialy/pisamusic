import SwiftUI
import UIKit

/// 单组件双布局果冻弹簧连续形变覆盖层：
/// - 展开/拖拽/收起期间由本层独占可见性（真实迷你条同帧隐藏）；
/// - 共享封面、歌名和控件按高度比收拢到迷你播放器的布局；
/// - 顶边跟手，底边携带惯性滞后与快甩拖尾；从有效热区开始拖动可打断进行中的动画。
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

    var body: some View {
        if presentation.isActive || presentation.isTransitioning {
            let progress = presentation.progress
            let inertia = presentation.inertiaSnapshot
            let morphActive = presentation.isTransitioning || presentation.isDragging || presentation.isSpringRunning || progress < 0.999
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
                        close: { presentation.dismiss(reduceMotion: reduceMotion) }
                    )
                    .frame(width: destination.width, height: destination.height)
                    .offset(x: -frame.cardBounds.minX, y: -frame.cardBounds.minY)
                    .opacity(frame.playerBackgroundAlpha)

                    // 2. 迷你条液态玻璃表面层（仅在收拢尾段混合接棒，消除双层灰白）。
                    if morphActive && frame.surfaceBlend > 0.005 {
                        let width = max(1, anchor.containerRect.width)
                        let height = max(1, anchor.containerRect.height)
                        Color.clear
                            .nativeGlassSurface(
                                in: RoundedRectangle(cornerRadius: anchor.cornerRadius, style: .continuous),
                                fallbackFill: PisaTheme.canvas.opacity(0.72)
                            )
                            .frame(width: width, height: height)
                            .scaleEffect(
                                x: frame.cardBounds.width / width, y: frame.cardBounds.height / height, anchor: .topLeading)
                            .opacity(frame.surfaceBlend)
                            .frame(width: frame.cardBounds.width, height: frame.cardBounds.height, alignment: .topLeading)
                            .background(palette.base.opacity(0.28 * frame.surfaceBlend * (1 - frame.surfaceBlend)))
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
                        ArtworkImage(asset: playback.currentTrack?.artwork ?? "DefaultTrackCover", remoteURL: playback.currentTrack?.remoteArtworkURL, reference: playback.currentTrack?.artworkReference, pixelSize: 720)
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
                        let titleScale = max(0.01, frame.titleScale)
                        let localX = frame.titleLeft - frame.cardBounds.minX
                        let localY = frame.titleCenterY - frame.cardBounds.minY
                        let titleWidth = max(1, frame.availableTitleWidth)
                        let artistColor = Color.white.opacity(0.72).mix(with: PisaTheme.secondary, by: frame.surfaceBlend)
                        let artistFontSize = min(17, miniArtistFontSize)
                        let miniTitleScale = max(0.01, min(23, miniTitleFontSize) / max(1, baseFontSize))

                        HStack(spacing: 0) {
                            Text(titleText)
                                .font(.system(size: baseFontSize, weight: frame.surfaceBlend > 0.5 ? .semibold : .bold))
                                .foregroundStyle(Color.white.mix(with: PisaTheme.text, by: frame.surfaceBlend))
                                .lineLimit(1)
                                .layoutPriority(1)

                            if anchor.layout == .compact && !artistText.isEmpty && frame.artistSuffixAlpha > 0.01 {
                                Text(" - \(artistText)")
                                    .font(.system(size: artistFontSize / miniTitleScale))
                                    .foregroundStyle(artistColor)
                                    .opacity(frame.artistSuffixAlpha)
                                    .lineLimit(1)
                            }
                        }
                        .frame(width: titleWidth / titleScale, alignment: .leading)
                        .scaleEffect(titleScale, anchor: .leading)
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
                .background {
                    // 阴影只处理轮廓，避免把播放器内容绘制成离屏阴影输入。
                    if morphActive {
                        RoundedRectangle(cornerRadius: frame.cardCornerRadius, style: .continuous)
                            .fill(.black)
                            .shadow(color: .black, radius: 16, y: 7)
                            .opacity(0.28 * (1 - progress * 0.4) * (1 - frame.surfaceBlend))
                    }
                }
                .scaleEffect(frame.pressLiftScale)
                .position(x: frame.cardBounds.midX, y: frame.cardBounds.midY)
            }
            .frame(width: destination.width, height: destination.height, alignment: .topLeading)
            .modifier(PlayerDismissGestureModifier(travelDistance: dismissTravelDistance))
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

    private var dismissTravelDistance: CGFloat {
        PlayerJellySpringMath.computeTravelDistance(
            fullTop: destination.minY,
            miniTop: anchor.containerRect.minY,
            containerHeight: destination.height
        )
    }
}

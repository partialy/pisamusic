import SwiftUI
import UIKit

/// 类 Apple Music 播放页主容器（iOS 唯一播放界面主题）：
/// - 强制沉浸深色流光 MeshGradient 底盘；
/// - 竖屏支持「大封面态 / 3D 弧面画廊切歌 / 歌词态 / 5 秒纯歌词模式」无缝共享元素过渡；
/// - 横屏 / iPad 自动切换左右分栏，收起歌词时左侧平滑居中；
/// - 形变转场期响应 morphFrame，隐藏自身封面/标题交由共享形变层独占渲染，杜绝双层重影。
struct NowPlayingView: View {
    static let lyricsPreferenceKey = "pisa.player.lyricsExpanded"

    private enum Sheet: Hashable, Identifiable {
        case queue, more, quality, tuning, sleepTimer, flowSettings

        var id: Self { self }
    }

    let safeArea: EdgeInsets
    var morphFrame: PlayerJellySpringMath.MorphFrame? = nil
    var dismissDragGesture: AnyGesture<DragGesture.Value> = AnyGesture(DragGesture(minimumDistance: 8))
    let close: () -> Void

    @Environment(PlaybackStore.self) private var playback
    @Environment(PlayerPresentationCoordinator.self) private var presentation
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Namespace private var playerStageNamespace

    @AppStorage(NowPlayingView.lyricsPreferenceKey) private var lyricsExpanded = false
    @AppStorage("pisa.player.remainingTimeMode") private var remainingTimeMode = true
    @AppStorage("pisa.player.showTranslation") private var showTranslation = true
    @AppStorage("pisa.player.showRomanization") private var showRomanization = false

    @State private var galleryModeEnabled = false
    @State private var galleryPreviewIndex = 0
    @State private var gallerySideReveal: Double = 0
    @State private var isGalleryExiting = false
    @State private var isPureLyricsMode = false
    @State private var bottomPanelHeight: CGFloat = 236
    @State private var pureLyricsTask: Task<Void, Never>? = nil
    @State private var toastMessage: String? = nil
    @State private var toastTask: Task<Void, Never>? = nil

    @State private var activeSheet: Sheet?
    @State private var pendingMoreAction: AppleMoreActionsSheet.ActionType?

    private var isMorphing: Bool { morphFrame != nil }
    private var activeTrack: TrackSummary? { playback.currentTrack }

    var body: some View {
        let trackAsset = activeTrack?.artwork ?? "DefaultTrackCover"

        GeometryReader { proxy in
            let wide = PlayerTargetGeometry.usesWideLayout(in: proxy.size, dynamicType: dynamicTypeSize)

            ZStack(alignment: .top) {
                FlowingCoverBackgroundView(
                    assetName: trackAsset,
                    config: playback.flowBackgroundConfig,
                    isPaused: isMorphing
                )

                VStack(spacing: 0) {
                    topGrabber(wide: wide)
                        .opacity(morphFrame?.topChromeAlpha ?? 1.0)

                    if wide {
                        let layout = PlayerTargetGeometry.Layout.wide(lyricsExpanded: lyricsExpanded)
                        TimelineView(.periodic(from: .now, by: 0.25)) { context in
                            AppleLandscapePlayerLayout(
                                currentTime: playback.position(at: context.date),
                                lyricsExpanded: $lyricsExpanded,
                                remainingTimeMode: $remainingTimeMode,
                                showTranslation: $showTranslation,
                                showRomanization: $showRomanization,
                                morphFrame: morphFrame,
                                onCoverFrame: { rect, radius in
                                    updateTargetGeometry(in: proxy.size, layout: layout, coverRect: rect, coverCornerRadius: radius)
                                },
                                onTitleFrame: { rect, fontSize in
                                    updateTargetGeometry(in: proxy.size, layout: layout, titleRect: rect, titleFontSize: fontSize)
                                },
                                onTitleDragStateChanged: { presentation.isTitleSwiping = $0 },
                                onSliderActiveChanged: { presentation.isSliderInteracting = $0 },
                                onScrollStateChanged: { presentation.isLyricsScrolling = $0 },
                                onMore: openMore,
                                onOpenQuality: { activeSheet = .quality },
                                onOpenTuning: { activeSheet = .tuning },
                                onOpenListenTogether: { showToast("一起听房间将在后续版本开放") },
                                onOpenSleepTimer: { activeSheet = .sleepTimer },
                                onOpenQueue: { activeSheet = .queue },
                                onSeek: { playback.seek(to: $0) }
                            )
                        }
                    } else {
                        portraitBody(availableSize: proxy.size)
                    }
                }
                .padding(.top, safeArea.top + PlayerTopChrome.topPadding)
                .padding(.bottom, safeArea.bottom + PlayerTopChrome.bottomPadding)
                .padding(.leading, safeArea.leading)
                .padding(.trailing, safeArea.trailing)

                if let toastMessage {
                    toastBanner(toastMessage)
                        .padding(.top, safeArea.top + 52)
                        .transition(.move(edge: .top).combined(with: .opacity))
                }
            }
            .frame(width: proxy.size.width, height: proxy.size.height)
        }
        .coordinateSpace(name: PlayerPresentationHostCoordinateSpace.expandedName)
        .ignoresSafeArea()
        .environment(\.colorScheme, .dark)
        .onChange(of: lyricsExpanded) { _, expanded in
            if expanded {
                galleryModeEnabled = false
                gallerySideReveal = 0
                schedulePureLyricsTimer()
            } else {
                cancelPureLyricsTimer()
                withAnimation(.easeOut(duration: 0.25)) { isPureLyricsMode = false }
            }
        }
        .onChange(of: galleryModeEnabled) { _, enabled in
            cancelPureLyricsTimer()
            if enabled {
                galleryPreviewIndex = playback.currentIndex
                withAnimation(.spring(response: 0.42, dampingFraction: 0.84)) {
                    gallerySideReveal = 1
                }
            } else {
                gallerySideReveal = 0
            }
        }
        .onAppear {
            galleryPreviewIndex = playback.currentIndex
            if galleryModeEnabled { gallerySideReveal = 1 }
            if lyricsExpanded { schedulePureLyricsTimer() }
        }
        .onDisappear {
            cancelPureLyricsTimer()
            toastTask?.cancel()
            presentation.isTitleSwiping = false
            presentation.isLyricsScrolling = false
            presentation.isGalleryDragging = false
            isGalleryExiting = false
        }
        .onChange(of: activeSheet) { _, sheet in
            if sheet != nil { cancelPureLyricsTimer() }
        }
        .sheet(item: $activeSheet, onDismiss: playerSheetDidDismiss) { sheet in
            Group {
                switch sheet {
                case .queue:
                    primarySheet(PlaybackQueueView())
                case .more:
                    if let track = activeTrack {
                        primarySheet(
                            AppleMoreActionsSheet(
                                track: track,
                                isLiked: playback.isFavorite(track),
                                qualityLabel: playback.selectedQuality.badgeText,
                                sleepTimerMinutes: playback.sleepTimerMinutes,
                                showTranslation: showTranslation,
                                onAction: { action in
                                    pendingMoreAction = action
                                    activeSheet = nil
                                }
                            )
                        )
                    }
                case .quality:
                    QualityPickerSheet()
                case .tuning:
                    PlaybackTuningSheet()
                case .sleepTimer:
                    SleepTimerSheet()
                case .flowSettings:
                    FlowBackgroundSettingsSheet()
                }
            }
            .environment(playback)
        }
    }

    @ViewBuilder
    private func primarySheet<Content: View>(_ content: Content) -> some View {
        let styled = content
            .preferredColorScheme(.dark)
            .presentationCornerRadius(34)
            .presentationBackground(.thinMaterial)

        if horizontalSizeClass == .regular {
            styled
                .presentationSizing(.page)
                .presentationDetents([.large])
        } else {
            styled
                .presentationDetents([.medium, .large])
                .presentationDragIndicator(.visible)
        }
    }

    private func topGrabber(wide: Bool) -> some View {
        ZStack(alignment: .top) {
            HStack {
                if !wide && galleryModeEnabled {
                    Text(AppleCoverGalleryMath.formatCounterText(currentIndex: galleryPreviewIndex, totalCount: playback.queue.count))
                        .font(.system(size: 12.5, weight: .bold).monospacedDigit())
                        .foregroundStyle(.white.opacity(0.94))
                        .padding(.horizontal, 12)
                        .frame(height: 30)
                        .nativeGlassSurface(in: Capsule(), tint: .white.opacity(0.14))
                        .padding(.leading, 24)
                        .transition(.opacity.combined(with: .scale(scale: 0.9)))
                }
                Spacer()
            }
            .frame(height: PlayerTopChrome.rowHeight)

            Button(action: close) {
                Capsule()
                    .fill(.white.opacity(0.44))
                    .frame(width: 58, height: 5)
                    .padding(.top, PlayerTopChrome.grabberInset)
                    .frame(width: 100, height: PlayerTopChrome.grabberHitHeight, alignment: .top)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .highPriorityGesture(dismissDragGesture)
            .accessibilityLabel("收起播放器")
            .accessibilityHint("点按或向下拖动")
        }
        .frame(height: PlayerTopChrome.rowHeight, alignment: .top)
    }

    private func portraitBody(availableSize: CGSize) -> some View {
        let metrics = PlayerPortraitLayoutMetrics(
            size: availableSize,
            safeArea: safeArea,
            bottomPanelHeight: bottomPanelHeight
        )
        let effectiveSideReveal = morphFrame.map { min(gallerySideReveal, $0.sideCoversReveal) } ?? gallerySideReveal

        return ZStack(alignment: .bottom) {
            // 竖屏主舞台：大封面/画廊 或 歌词态（共享 @Namespace 丝滑飞行，平板竖屏居中收敛）
            VStack(spacing: 0) {
                if lyricsExpanded {
                    TimelineView(.periodic(from: .now, by: 0.25)) { context in
                        AppleLyricsStageView(
                            track: activeTrack,
                            currentTime: playback.position(at: context.date),
                            showTranslation: $showTranslation,
                            showRomanization: $showRomanization,
                            isPureLyricsMode: isPureLyricsMode,
                            bottomPanelHeight: bottomPanelHeight,
                            lyricsBodyAlpha: morphFrame?.lyricsBodyAlpha ?? 1.0,
                            moreButtonAlpha: morphFrame?.moreButtonAlpha ?? 1.0,
                            hideHeaderIdentity: isMorphing,
                            stageNamespace: playerStageNamespace,
                            onSmallCoverFrame: { rect in
                                updateTargetGeometry(in: availableSize, layout: .lyrics, coverRect: rect, coverCornerRadius: 14)
                            },
                            onHeaderTitleFrame: { rect in
                                updateTargetGeometry(in: availableSize, layout: .lyrics, titleRect: rect, titleFontSize: 16.5)
                            },
                            onDoubleTapCover: {
                                withAnimation(.spring(response: 0.48, dampingFraction: 0.84)) {
                                    lyricsExpanded = false
                                }
                            },
                            onMore: openMore,
                            onUserInteraction: { schedulePureLyricsTimer() },
                            onRestoreFromPure: {
                                withAnimation(.easeOut(duration: 0.32)) {
                                    isPureLyricsMode = false
                                }
                                schedulePureLyricsTimer()
                            },
                            onScrollStateChanged: { scrolling in
                                presentation.isLyricsScrolling = scrolling
                                if scrolling { cancelPureLyricsTimer() } else { schedulePureLyricsTimer() }
                            },
                            onSeek: { playback.seek(to: $0) }
                        )
                    }
                    .frame(maxWidth: metrics.lyricsMaxWidth)
                    .frame(maxWidth: .infinity)
                    .transition(.opacity)
                } else {
                    VStack(spacing: 0) {
                        Spacer(minLength: 4)

                        ZStack {
                            if galleryModeEnabled {
                                AppleCoverGalleryView(
                                    tracks: playback.queue,
                                    currentIndex: playback.currentIndex,
                                    previewIndex: $galleryPreviewIndex,
                                    cardSize: metrics.galleryCardSize,
                                    sideReveal: effectiveSideReveal,
                                    hideCenterCard: isMorphing,
                                    stageNamespace: playerStageNamespace,
                                    onDragStateChanged: { presentation.isGalleryDragging = $0 },
                                    onCenterCardFrame: { rect in
                                        updateTargetGeometry(in: availableSize, layout: .cover, coverRect: rect, coverCornerRadius: 22)
                                    },
                                    onSelectIndex: { index in
                                        playback.selectTrack(at: index)
                                    },
                                    onExitGallery: { exitGallery() }
                                )
                                .allowsHitTesting(!isGalleryExiting)
                                .transition(.opacity)
                            } else {
                                AppleCoverCardView(
                                    asset: activeTrack?.artwork ?? "DefaultTrackCover",
                                    size: metrics.coverSize,
                                    isPlaying: playback.isPlaying,
                                    cornerRadius: 22,
                                    showReflection: true,
                                    reflectionAlpha: morphFrame?.reflectionAlpha ?? 1.0,
                                    hideCardContent: isMorphing,
                                    stageNamespace: playerStageNamespace,
                                    onCoverFrame: { rect, radius in
                                        updateTargetGeometry(in: availableSize, layout: .cover, coverRect: rect, coverCornerRadius: radius)
                                    },
                                    onDoubleTap: {
                                        withAnimation(.spring(response: 0.48, dampingFraction: 0.84)) {
                                            lyricsExpanded = true
                                        }
                                    },
                                    onLongPress: {
                                        withAnimation(.spring(response: 0.42, dampingFraction: 0.84)) {
                                            galleryModeEnabled = true
                                        }
                                    }
                                )
                                .transition(.opacity)
                            }
                        }
                        .frame(height: max(metrics.coverSize + 36, metrics.stageHeight))

                        Spacer(minLength: 4)

                        AppleTitleSwipeRow(
                            title: activeTrack?.title ?? "暂无播放",
                            artist: activeTrack?.artist ?? "选择音乐开始播放",
                            sourceTag: activeTrack?.sourceTag,
                            switchDirection: playback.lastSwitchDirection,
                            switchRevision: playback.switchRevision,
                            canSwipe: !galleryModeEnabled && !isMorphing,
                            hideTitle: isMorphing,
                            moreButtonAlpha: morphFrame?.moreButtonAlpha ?? 1.0,
                            stageNamespace: playerStageNamespace,
                            onTitleFrame: { rect in
                                updateTargetGeometry(in: availableSize, layout: .cover, titleRect: rect, titleFontSize: 21)
                            },
                            onDragStateChanged: { presentation.isTitleSwiping = $0 },
                            onSwipeNext: { playback.playNext() },
                            onSwipePrevious: { playback.playPrevious() },
                            onMore: openMore
                        )
                        .frame(maxWidth: metrics.alignedWidth)
                        .padding(.horizontal, metrics.sideMargin)
                        .padding(.bottom, 10)
                    }
                    .padding(.bottom, bottomPanelHeight)
                    .transition(.opacity)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)

            // 底部统一控制面板（进纯歌词模式时向下滑出淡出；iPad 竖屏与封面宽度对齐居中）
            AppleTransportControlsView(
                remainingTimeMode: $remainingTimeMode,
                showGalleryButton: true,
                galleryActive: galleryModeEnabled,
                lyricsExpanded: lyricsExpanded,
                showUtilityRow: true,
                progressBarAlpha: morphFrame?.progressBarAlpha ?? 1.0,
                transportAlpha: morphFrame?.transportAlpha ?? 1.0,
                volumeAlpha: morphFrame?.volumeAlpha ?? 1.0,
                utilityAlpha: morphFrame?.bottomUtilityAlpha ?? 1.0,
                onSliderActiveChanged: { active in
                    presentation.isSliderInteracting = active
                    if active { cancelPureLyricsTimer() } else { schedulePureLyricsTimer() }
                },
                onOpenQuality: { activeSheet = .quality },
                onOpenTuning: { activeSheet = .tuning },
                onOpenListenTogether: { showToast("一起听房间将在后续版本开放") },
                onToggleGallery: {
                    if galleryModeEnabled {
                        exitGallery()
                    } else {
                        withAnimation(.spring(response: 0.42, dampingFraction: 0.84)) {
                            lyricsExpanded = false
                            galleryModeEnabled = true
                        }
                    }
                },
                onToggleLyrics: {
                    if galleryModeEnabled {
                        exitGallery(expandLyrics: true)
                    } else {
                        withAnimation(.spring(response: 0.48, dampingFraction: 0.84)) {
                            lyricsExpanded.toggle()
                        }
                    }
                },
                onOpenQueue: { activeSheet = .queue }
            )
            .frame(maxWidth: metrics.alignedWidth)
            .padding(.horizontal, metrics.sideMargin)
            .padding(.top, 4)
            .padding(.bottom, 8)
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { h in
                if h > 100 { bottomPanelHeight = h }
            }
            .offset(y: (lyricsExpanded && isPureLyricsMode) ? bottomPanelHeight + 28 : 0)
            .opacity((lyricsExpanded && isPureLyricsMode) ? 0 : 1)
            .allowsHitTesting(!(lyricsExpanded && isPureLyricsMode))
        }
    }

    private func exitGallery(expandLyrics: Bool = false) {
        guard galleryModeEnabled, !isGalleryExiting else { return }
        isGalleryExiting = true
        withAnimation(.easeIn(duration: 0.20)) {
            gallerySideReveal = 0
        } completion: {
            guard isGalleryExiting else { return }
            withAnimation(.spring(response: 0.42, dampingFraction: 0.84)) {
                galleryModeEnabled = false
                if expandLyrics { lyricsExpanded = true }
            }
            isGalleryExiting = false
        }
    }

    private func toastBanner(_ message: String) -> some View {
        Text(message)
            .font(.subheadline.weight(.medium))
            .foregroundStyle(.white)
            .padding(.horizontal, 16)
            .padding(.vertical, 9)
            .nativeGlassSurface(in: Capsule(), tint: .black.opacity(0.32))
    }

    private func showToast(_ message: String) {
        toastTask?.cancel()
        withAnimation(.spring(response: 0.30, dampingFraction: 0.82)) {
            toastMessage = message
        }
        toastTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(1.8))
            guard !Task.isCancelled else { return }
            withAnimation(.easeOut(duration: 0.24)) {
                toastMessage = nil
            }
        }
    }

    private func openMore() {
        guard activeTrack != nil else { return }
        activeSheet = .more
    }

    private func playerSheetDidDismiss() {
        if let action = pendingMoreAction {
            pendingMoreAction = nil
            handleMoreAction(action)
        }
        schedulePureLyricsTimer()
    }

    private func handleMoreAction(_ action: AppleMoreActionsSheet.ActionType) {
        switch action {
        case .favorite:
            playback.toggleFavoriteCurrent()
            showToast(playback.isFavorite(activeTrack) ? "已加入喜欢" : "已取消喜欢")
        case .listenTogether:
            showToast("一起听房间将在后续版本开放")
        case .addToPlaylist:
            showToast("演示模式暂不支持写入歌单")
        case .sleepTimer:
            activeSheet = .sleepTimer
        case .download:
            showToast("已加入模拟下载队列")
        case .tuning:
            activeSheet = .tuning
        case .effects:
            showToast("音效面板将在后续版本开放")
        case .quality:
            activeSheet = .quality
        case .detail:
            if let t = activeTrack {
                showToast("\(t.title) · \(t.album)")
            }
        case .share:
            showToast("分享链接已模拟复制")
        case .toggleTranslation:
            showTranslation.toggle()
        case .flowBackground:
            activeSheet = .flowSettings
        }
    }

    private func schedulePureLyricsTimer() {
        cancelPureLyricsTimer()
        guard lyricsExpanded, !isPureLyricsMode, !isMorphing,
              !presentation.isSliderInteracting, !presentation.isLyricsScrolling,
              activeSheet == nil, pendingMoreAction == nil else {
            return
        }
        pureLyricsTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(5))
            guard !Task.isCancelled, lyricsExpanded, !isMorphing,
                  !presentation.isSliderInteracting, !presentation.isLyricsScrolling, activeSheet == nil else {
                return
            }
            withAnimation(.easeInOut(duration: 0.45)) {
                isPureLyricsMode = true
            }
        }
    }

    private func cancelPureLyricsTimer() {
        pureLyricsTask?.cancel()
        pureLyricsTask = nil
    }

    private func updateTargetGeometry(
        in viewport: CGSize,
        layout: PlayerTargetGeometry.Layout,
        coverRect: CGRect? = nil,
        coverCornerRadius: CGFloat? = nil,
        titleRect: CGRect? = nil,
        titleFontSize: CGFloat? = nil
    ) {
        guard !presentation.isDragging else { return }
        let wide = PlayerTargetGeometry.usesWideLayout(in: viewport, dynamicType: dynamicTypeSize)
        let currentLayout: PlayerTargetGeometry.Layout = wide ? .wide(lyricsExpanded: lyricsExpanded) : (lyricsExpanded ? .lyrics : .cover)
        guard layout == currentLayout else { return }

        let cached = presentation.targetGeometry
        var current = PlayerTargetGeometry(
            viewport: viewport,
            layout: layout,
            coverRect: .zero,
            coverCornerRadius: 22,
            titleRect: .zero,
            titleFontSize: 21
        ).resolving(cached)
        if let coverRect, coverRect.width > 10, coverRect.height > 10, let coverCornerRadius {
            current.coverRect = coverRect
            current.coverCornerRadius = coverCornerRadius
        }
        if let titleRect, titleRect.width > 10, titleRect.height > 0, let titleFontSize {
            current.titleRect = titleRect
            current.titleFontSize = titleFontSize
        }
        if cached != current { presentation.targetGeometry = current }
    }
}

#if DEBUG
#Preview("类 AM 播放器 · 竖屏") {
    NowPlayingView(safeArea: EdgeInsets(), close: {})
        .environment(PlaybackStore.mock())
        .environment(PlayerPresentationCoordinator())
}

#Preview("类 AM 播放器 · 横屏", traits: .landscapeLeft) {
    NowPlayingView(safeArea: EdgeInsets(), close: {})
        .environment(PlaybackStore.mock())
        .environment(PlayerPresentationCoordinator())
}
#endif

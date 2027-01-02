import SwiftUI
import UIKit

extension EnvironmentValues {
    @Entry var playerVisualsActive = true
}

/// 类 Apple Music 播放页主容器（iOS 唯一播放界面主题）：
/// - 强制沉浸深色流光 MeshGradient 底盘；
/// - 竖屏支持「大封面态 / 3D 弧面画廊切歌 / 歌词态 / 5 秒纯歌词模式」无缝共享元素过渡；
/// - 横屏 / iPad 自动切换左右分栏，收起歌词时左侧平滑居中；
/// - 形变转场期响应 morphFrame，隐藏自身封面/标题交由共享形变层独占渲染，杜绝双层重影。
struct NowPlayingView: View {

    private enum Sheet: Hashable, Identifiable {
        case quality, tuning, sleepTimer, flowSettings, lyricSettings
        case detail(TrackSummary), addToPlaylist(TrackSummary), download(TrackSummary)

        var id: Self { self }
    }

    let safeArea: EdgeInsets
    var viewportSize: CGSize? = nil
    var morphFrame: PlayerJellySpringMath.MorphFrame? = nil
    let close: () -> Void

    @Environment(PlaybackStore.self) private var playback
    @Environment(PlayerPresentationCoordinator.self) private var presentation
    @Environment(DownloadManager.self) private var downloadManager: DownloadManager?
    @Environment(AccountLibraryStore.self) private var accountLibrary: AccountLibraryStore?
    @Environment(\.bootstrapStore) private var bootstrapStore
    @Environment(\.openAccount) private var openAccount
    @Environment(\.openAccountFeature) private var openAccountFeature
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @Namespace private var playerStageNamespace

    @StoredPreference(PreferenceKeys.lyricsExpanded) private var lyricsExpanded
    @StoredPreference(PreferenceKeys.remainingTimeMode) private var remainingTimeMode
    @StoredPreference(PreferenceKeys.showTranslation) private var showTranslation
    @StoredPreference(PreferenceKeys.showRomanization) private var showRomanization

    @State private var galleryModeEnabled = false
    @State private var galleryPreviewIndex = 0
    @State private var gallerySideReveal: Double = 0
    @State private var isGalleryExiting = false
    @State private var isPureLyricsMode = false
    @State private var usesWideLayout = false
    @State private var bottomPanelHeight: CGFloat = 236
    @State private var pureLyricsTask: Task<Void, Never>? = nil
    @State private var toastMessage: PisaMessage?

    @State private var activeSheet: Sheet?
    @State private var queueTab: PlaybackQueueTab = .queue

    private var isMorphing: Bool { morphFrame != nil }
    private var isTabletMoving: Bool { presentation.style == .slide && presentation.isTransitioning }
    private var activeTrack: TrackSummary? { playback.currentTrack }
    private var queueExpanded: Bool { presentation.isQueuePanelPresented }
    private var panelExpanded: Bool { lyricsExpanded || queueExpanded }

    var body: some View {
        let trackAsset = activeTrack?.artwork ?? "DefaultTrackCover"

        GeometryReader { proxy in
            let size = viewportSize ?? proxy.size
            let contentWidth = max(1, size.width - safeArea.leading - safeArea.trailing)
            let contentHeight = max(1, size.height - safeArea.top - safeArea.bottom - PlayerTopChrome.topPadding - PlayerTopChrome.bottomPadding)
            let wide = PlayerTargetGeometry.usesWideLayout(in: size, dynamicType: dynamicTypeSize)

            ZStack(alignment: .top) {
                FlowingCoverBackgroundView(
                    assetName: trackAsset,
                    config: playback.flowBackgroundConfig,
                    isPaused: isMorphing || isTabletMoving || activeSheet != nil,
                    remoteURL: activeTrack?.remoteArtworkURL, reference: activeTrack?.artworkReference
                )
                .frame(width: size.width, height: size.height)

                VStack(spacing: 0) {
                    topGrabber(wide: wide)
                        .opacity(morphFrame?.topChromeAlpha ?? 1.0)

                    if wide {
                        let layout = PlayerTargetGeometry.Layout.wide(panelExpanded: panelExpanded)
                        AppleLandscapePlayerLayout(
                            lyricsExpanded: lyricsExpanded,
                            queueExpanded: queueExpanded,
                            queueTab: $queueTab,
                            remainingTimeMode: $remainingTimeMode,
                            showTranslation: $showTranslation,
                            showRomanization: $showRomanization,
                            morphFrame: morphFrame,
                            onCoverFrame: { rect, radius in
                                updateTargetGeometry(in: size, layout: layout, coverRect: rect, coverCornerRadius: radius)
                            },
                            onTitleFrame: { rect, fontSize in
                                updateTargetGeometry(in: size, layout: layout, titleRect: rect, titleFontSize: fontSize)
                            },
                            onTitleDragStateChanged: { presentation.isTitleSwiping = $0 },
                            onSliderActiveChanged: { presentation.isSliderInteracting = $0 },
                            onScrollStateChanged: { presentation.isLyricsScrolling = $0 },
                            onMore: handleMoreAction,
                            onOpenQuality: { activeSheet = .quality },
                            onOpenTuning: { activeSheet = .tuning },
                            onOpenListenTogether: { showToast("一起听房间将在后续版本开放") },
                            onOpenSleepTimer: { activeSheet = .sleepTimer },
                            onOpenQueue: toggleQueue,
                            onToggleLyrics: toggleLyrics,
                            onSeek: { playback.seek(to: $0) }
                        )
                    } else {
                        portraitBody(availableSize: size)
                    }
                }
                .frame(width: viewportSize == nil ? nil : contentWidth,
                       height: viewportSize == nil ? nil : contentHeight)
                .padding(.top, safeArea.top + PlayerTopChrome.topPadding)
                .padding(.bottom, safeArea.bottom + PlayerTopChrome.bottomPadding)
                .padding(.leading, safeArea.leading)
                .padding(.trailing, safeArea.trailing)
            }
            .frame(width: size.width, height: size.height)
            .pisaToast($toastMessage, identifier: "player.toast", topInset: safeArea.top + 52, duration: 1.8)
            .onChange(of: wide, initial: true) { _, wide in
                usesWideLayout = wide
                if wide { isPureLyricsMode = false }
                schedulePureLyricsTimer()
            }
        }
        .coordinateSpace(name: PlayerPresentationHostCoordinateSpace.expandedName)
        .ignoresSafeArea(edges: viewportSize == nil ? .all : [])
        .environment(\.colorScheme, .dark)
        .environment(\.playerVisualsActive, !isMorphing && !isTabletMoving && activeSheet == nil)
        .onChange(of: presentation.isFullyExpanded, initial: true) { _, expanded in
            if expanded, let action = presentation.takePendingMoreAction() {
                handleMoreAction(action)
            }
        }
        .onChange(of: isMorphing) { _, _ in schedulePureLyricsTimer() }
        .onChange(of: isTabletMoving) { _, _ in schedulePureLyricsTimer() }
        .onChange(of: scenePhase) { _, _ in schedulePureLyricsTimer() }
        .onChange(of: activeTrack?.id) { _, _ in
            if playback.currentLyrics.isEmpty { isPureLyricsMode = false }
            schedulePureLyricsTimer()
        }
        .onChange(of: playback.lyricState) { _, _ in
            if playback.currentLyrics.isEmpty { restoreControls() }
            schedulePureLyricsTimer()
        }
        .onChange(of: lyricsExpanded) { _, expanded in
            if expanded {
                closeQueue()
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
            if lyricsExpanded && !queueExpanded { schedulePureLyricsTimer() }
        }
        .onDisappear {
            cancelPureLyricsTimer()
            toastMessage = nil
            presentation.isTitleSwiping = false
            presentation.isLyricsScrolling = false
            presentation.isGalleryDragging = false
            presentation.lyricsInteractionFrame = nil
            presentation.queueInteractionFrame = nil
            isGalleryExiting = false
        }
        .onChange(of: activeSheet) { _, sheet in
            if sheet != nil { cancelPureLyricsTimer() }
        }
        .sheet(item: $activeSheet, onDismiss: playerSheetDidDismiss) { sheet in
            PisaModal(
                size: sheet == .lyricSettings ? .form : .compact,
                phoneDetents: sheet == .lyricSettings ? [.large] : sheet == .quality ? [.medium, .large] : [.medium],
                tabletIdealHeight: 400,
                usesMaterial: sheet != .lyricSettings
            ) {
                switch sheet {
                case .quality:
                    QualityPickerSheet()
                case .tuning:
                    PlaybackTuningSheet()
                case .sleepTimer:
                    SleepTimerSheet()
                case .flowSettings:
                    FlowBackgroundSettingsSheet()
                case .lyricSettings:
                    PlayerLyricSettingsSheet()
                case .detail(let track):
                    TrackDetailContent(track: track)
                case .addToPlaylist(let track):
                    AddTracksSheet(request: .init(tracks: [track]))
                        .environment(accountLibrary)
                        .environment(\.postMessage, { toastMessage = $0 })
                case .download(let track):
                    if let downloadManager {
                        DownloadRequestSheet(
                            request: .init(tracks: [track]),
                            onLogin: { close(); openAccount() },
                            onRedeem: { close(); openAccountFeature(.redemption) }
                        )
                        .environment(downloadManager)
                        .environment(\.bootstrapStore, bootstrapStore)
                        .environment(\.postMessage, { toastMessage = $0 })
                    }
                }
            }
            .environment(playback)
            .preferredColorScheme(.dark)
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
                    .frame(width: 100, height: PlayerTopChrome.rowHeight, alignment: .top)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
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

        let hidesControls = lyricsExpanded && !queueExpanded && isPureLyricsMode

        return VStack(spacing: 0) {
            // 竖屏主舞台：大封面/画廊 或 歌词态（共享 @Namespace 丝滑飞行，平板竖屏居中收敛）
            VStack(spacing: 0) {
                if panelExpanded {
                    AppleLyricsStageView(
                        track: activeTrack,
                        showTranslation: $showTranslation,
                        showRomanization: $showRomanization,
                        isPureLyricsMode: isPureLyricsMode,
                        queueExpanded: queueExpanded,
                        queueTab: $queueTab,
                        lyricsBodyAlpha: morphFrame?.lyricsBodyAlpha ?? 1.0,
                        moreButtonAlpha: morphFrame?.moreButtonAlpha ?? 1.0,
                        hideHeaderIdentity: isMorphing,
                        stageNamespace: playerStageNamespace,
                        onSmallCoverFrame: { rect in
                            updateTargetGeometry(in: availableSize, layout: .compactPanel, coverRect: rect, coverCornerRadius: 14)
                        },
                        onHeaderTitleFrame: { rect in
                            updateTargetGeometry(in: availableSize, layout: .compactPanel, titleRect: rect, titleFontSize: 16.5)
                        },
                        onDoubleTapCover: {
                            withAnimation(.spring(response: 0.48, dampingFraction: 0.84)) {
                                closeQueue()
                                lyricsExpanded = false
                            }
                        },
                        onMore: handleMoreAction,
                        onUserInteraction: { schedulePureLyricsTimer() },
                        onRestoreFromPure: restoreControls,
                        onScrollStateChanged: { scrolling in
                            presentation.isLyricsScrolling = scrolling
                            if scrolling { cancelPureLyricsTimer() } else { schedulePureLyricsTimer() }
                        },
                        onSeek: { playback.seek(to: $0) }
                    )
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
                                    },
                                    remoteURL: activeTrack?.remoteArtworkURL, reference: activeTrack?.artworkReference
                                )
                                .transition(.opacity)
                            }
                        }
                        .frame(height: max(metrics.coverSize + 36, metrics.stageHeight))

                        Spacer(minLength: 4)

                        AppleTitleSwipeRow(
                            title: activeTrack?.title ?? "暂无播放",
                            artist: activeTrack?.artist ?? "选择音乐开始播放",
                            sourceBadge: activeTrack?.sourceBadge,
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
                            showTranslation: showTranslation,
                            onMore: handleMoreAction
                        )
                        .frame(maxWidth: metrics.alignedWidth)
                        .padding(.horizontal, metrics.sideMargin)
                        .padding(.bottom, 10)
                    }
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
                queueExpanded: queueExpanded,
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
                            closeQueue()
                            lyricsExpanded = false
                            galleryModeEnabled = true
                        }
                    }
                },
                onToggleLyrics: toggleLyrics,
                onOpenQueue: toggleQueue
            )
            .frame(maxWidth: metrics.alignedWidth)
            .padding(.horizontal, metrics.sideMargin)
            .padding(.top, 4)
            .padding(.bottom, 8)
            .fixedSize(horizontal: false, vertical: true)
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { h in
                if h > 100 { bottomPanelHeight = h }
            }
            .offset(y: hidesControls && !reduceMotion ? bottomPanelHeight * 0.65 : 0)
            .opacity(hidesControls ? 0 : 1)
            .frame(height: hidesControls ? 0 : nil, alignment: .top)
            .clipped()
            .allowsHitTesting(!hidesControls)
            .accessibilityHidden(hidesControls)
            .layoutPriority(1)
        }
    }

    private func toggleQueue() {
        cancelPureLyricsTimer()
        withAnimation(.spring(response: 0.48, dampingFraction: 0.84)) {
            if queueExpanded {
                closeQueue()
            } else {
                lyricsExpanded = false
                isPureLyricsMode = false
                galleryModeEnabled = false
                gallerySideReveal = 0
                queueTab = .queue
                presentation.isQueuePanelPresented = true
            }
        }
    }

    private func closeQueue() {
        if queueExpanded {
            presentation.isQueuePanelPresented = false
            presentation.queueInteractionFrame = nil
        }
    }

    private func toggleLyrics() {
        if galleryModeEnabled {
            exitGallery(expandLyrics: true)
        } else {
            withAnimation(.spring(response: 0.48, dampingFraction: 0.84)) {
                if queueExpanded {
                    closeQueue()
                    lyricsExpanded = true
                } else {
                    lyricsExpanded.toggle()
                }
            }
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

    private func showToast(_ message: String, tone: PisaMessage.Tone = .info) {
        toastMessage = PisaMessage(message, tone: tone)
    }

    private func playerSheetDidDismiss() {
        schedulePureLyricsTimer()
    }

    private func handleMoreAction(_ action: PlayerMoreAction) {
        cancelPureLyricsTimer()
        switch action {
        case .favorite:
            playback.toggleFavoriteCurrent()

        case .listenTogether:
            showToast("一起听房间将在后续版本开放")
        case .addToPlaylist:
            if let track = activeTrack { activeSheet = .addToPlaylist(track) }
        case .appendQueue:
            if let track = activeTrack {
                toastMessage = playback.appendToQueue([track]).message(target: "播放队列")
            }
        case .sleepTimer:
            activeSheet = .sleepTimer
        case .download:
            guard let track = activeTrack else { break }
            guard downloadManager != nil else {
                showToast("下载功能将在后续版本开放")
                break
            }
            if let blocked = SongDownloadPrecheck.blockedMessage(for: track, bootstrap: bootstrapStore?.configuration) {
                showToast(blocked)
            } else {
                activeSheet = .download(track)
            }
        case .tuning:
            activeSheet = .tuning
        case .effects:
            showToast("音效面板将在后续版本开放")
        case .quality:
            activeSheet = .quality
        case .detail:
            if let track = activeTrack { activeSheet = .detail(track) }
        case .toggleTranslation:
            showTranslation = !showTranslation || showRomanization
            showRomanization = false
        case .lyricSettings:
            activeSheet = .lyricSettings
        case .flowBackground:
            activeSheet = .flowSettings
        }
        if activeSheet == nil { schedulePureLyricsTimer() }
    }

    private var canEnterPureLyrics: Bool {
        scenePhase == .active && presentation.isActive && !usesWideLayout && lyricsExpanded && !queueExpanded
            && !isPureLyricsMode && !isMorphing && !isTabletMoving && !playback.currentLyrics.isEmpty
            && !presentation.isSliderInteracting && !presentation.isLyricsScrolling
            && activeSheet == nil
    }

    private func schedulePureLyricsTimer() {
        cancelPureLyricsTimer()
        guard canEnterPureLyrics else { return }
        pureLyricsTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(5))
            guard !Task.isCancelled, canEnterPureLyrics else { return }
            withAnimation(reduceMotion ? nil : .timingCurve(0.28, 0.08, 0.28, 1, duration: 0.46)) {
                isPureLyricsMode = true
            }
        }
    }

    private func restoreControls() {
        guard isPureLyricsMode else { return }
        withAnimation(reduceMotion ? nil : .timingCurve(0.28, 0.08, 0.28, 1, duration: 0.46)) {
            isPureLyricsMode = false
        }
        schedulePureLyricsTimer()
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
        guard presentation.style == .jelly, !presentation.isDragging else { return }
        let wide = PlayerTargetGeometry.usesWideLayout(in: viewport, dynamicType: dynamicTypeSize)
        let currentLayout: PlayerTargetGeometry.Layout = wide ? .wide(panelExpanded: panelExpanded) : (panelExpanded ? .compactPanel : .cover)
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

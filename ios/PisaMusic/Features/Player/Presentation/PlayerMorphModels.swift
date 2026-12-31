import CoreGraphics
import SwiftUI

/// 迷你播放器在宿主窗口坐标空间中的静止几何快照。
struct PlayerAnchorGeometry: Equatable {
    var layout: MiniPlayerLayout
    var containerRect: CGRect
    var coverRect: CGRect
    var titleRect: CGRect
    var controlsRect: CGRect
    var cornerRadius: CGFloat
    var coverCornerRadius: CGFloat
    func offsetBy(dx: CGFloat, dy: CGFloat) -> PlayerAnchorGeometry {
        var shifted = self
        shifted.containerRect = containerRect.offsetBy(dx: dx, dy: dy)
        shifted.coverRect = coverRect.offsetBy(dx: dx, dy: dy)
        shifted.titleRect = titleRect.offsetBy(dx: dx, dy: dy)
        shifted.controlsRect = controlsRect.offsetBy(dx: dx, dy: dy)
        return shifted
    }

    static func fallback(
        in size: CGSize,
        safeArea: EdgeInsets,
        usesNativeAccessory: Bool,
        compactNavigationHidden: Bool = false
    ) -> PlayerAnchorGeometry {
        let safeWidth = size.width - safeArea.leading - safeArea.trailing
        let sideMargin = usesNativeAccessory ? 16 : MiniPlayerLayout.overlaySideMargin
        let availableWidth = max(1, safeWidth - sideMargin * 2)
        let layout: MiniPlayerLayout = usesNativeAccessory ? .compact : .overlay(availableWidth: availableWidth)
        let width = min(layout.maxWidth, availableWidth)
        let bottomMargin = usesNativeAccessory ? (compactNavigationHidden ? 0 : 60) : MiniPlayerLayout.overlayBottomMargin
        let x = safeArea.leading + (safeWidth - width) * 0.5
        let y = max(0, size.height - safeArea.bottom - bottomMargin - layout.height)
        return estimated(in: CGRect(x: x, y: y, width: width, height: layout.height), layout: layout)
    }

    static func estimated(in container: CGRect, layout: MiniPlayerLayout) -> PlayerAnchorGeometry {
        let buttonSize = MiniPlayerLayout.buttonSize
        let coverInset = layout.leadingInset + (layout == .tablet ? layout.controlsWidth(layout.leadingControls) + layout.sectionSpacing : 0)
        let cover = CGRect(
            x: container.minX + coverInset, y: container.midY - layout.coverSize / 2,
            width: layout.coverSize, height: layout.coverSize
        )
        let controlsWidth = layout.controlsWidth(layout.trailingControls)
        let controls = CGRect(
            x: container.maxX - layout.trailingInset - controlsWidth, y: container.midY - buttonSize / 2,
            width: controlsWidth, height: buttonSize
        )
        let titleX = cover.maxX + MiniPlayerLayout.artworkSpacing
        let title = CGRect(
            x: titleX, y: container.midY - (layout == .tablet ? 17 : 9),
            width: max(1, controls.minX - layout.sectionSpacing - titleX), height: 18
        )
        return PlayerAnchorGeometry(
            layout: layout,
            containerRect: container,
            coverRect: cover,
            titleRect: title,
            controlsRect: controls,
            cornerRadius: container.height / 2,
            coverCornerRadius: layout.coverCornerRadius
        )
    }
}

/// 播放页头部的视觉把手与触控区域共用度量。
enum PlayerTopChrome {
    static let topPadding: CGFloat = 4
    static let rowHeight: CGFloat = 44
    static let bottomPadding: CGFloat = 8
    static let grabberInset: CGFloat = 5
}

/// 展开播放页在宿主窗口坐标空间中的静止目标快照。
struct PlayerTargetGeometry: Equatable {
    enum Layout: Equatable {
        case cover
        case compactPanel
        case wide(panelExpanded: Bool)
    }

    let viewport: CGSize
    let layout: Layout
    var coverRect: CGRect
    var coverCornerRadius: CGFloat
    var titleRect: CGRect
    var titleFontSize: CGFloat

    static func usesWideLayout(in size: CGSize, dynamicType: DynamicTypeSize) -> Bool {
        size.width >= 680 && size.width > size.height && !dynamicType.isAccessibilitySize
    }

    func resolving(_ measured: PlayerTargetGeometry?) -> PlayerTargetGeometry {
        guard let measured, measured.viewport == viewport, measured.layout == layout else { return self }
        var resolved = self
        if measured.coverRect.width > 10 && measured.coverRect.height > 10 {
            resolved.coverRect = measured.coverRect
            resolved.coverCornerRadius = measured.coverCornerRadius
        }
        if measured.titleRect.width > 10 && measured.titleRect.height > 0 {
            resolved.titleRect = measured.titleRect
            resolved.titleFontSize = measured.titleFontSize
        }
        return resolved
    }

    /// 首次打开先提供当前布局的近似坐标，布局完成后由实测位置接管。
    static func estimated(
        in destination: CGRect,
        safeArea: EdgeInsets,
        layout: Layout,
        bottomPanelHeight: CGFloat = 236
    ) -> PlayerTargetGeometry {
        if case .wide(let panelExpanded) = layout {
            let safeW = max(1, destination.width - safeArea.leading - safeArea.trailing)
            let bodyTop = destination.minY + safeArea.top + PlayerTopChrome.topPadding + PlayerTopChrome.rowHeight
            let bodyHeight = max(1, destination.maxY - bodyTop - safeArea.bottom - PlayerTopChrome.bottomPadding)
            let metrics = PlayerWideLayoutMetrics(size: CGSize(width: safeW, height: bodyHeight))
            let columnsWidth = panelExpanded ? metrics.contentWidth : metrics.leftColumnWidth
            let originX = destination.minX + safeArea.leading + (safeW - columnsWidth) * 0.5
            let coverY = bodyTop + metrics.stageTopInset
            let titleY = max(coverY + metrics.coverSize + metrics.minimumCoverGap,
                             coverY + metrics.usableHeight - metrics.controlsHeightEstimate)
            return PlayerTargetGeometry(
                viewport: destination.size,
                layout: layout,
                coverRect: CGRect(
                    x: originX + (metrics.leftColumnWidth - metrics.coverSize) * 0.5,
                    y: coverY,
                    width: metrics.coverSize,
                    height: metrics.coverSize
                ),
                coverCornerRadius: metrics.coverCornerRadius,
                titleRect: CGRect(
                    x: originX,
                    y: titleY,
                    width: max(80, metrics.leftColumnWidth - 46),
                    height: 44
                ),
                titleFontSize: metrics.titleFontSize
            )
        }

        let metrics = PlayerPortraitLayoutMetrics(
            size: destination.size,
            safeArea: safeArea,
            bottomPanelHeight: bottomPanelHeight
        )
        let safeOriginX = destination.minX + safeArea.leading

        if layout == .compactPanel {
            let lyricsLeft = safeOriginX + (metrics.contentContainerWidth - metrics.lyricsMaxWidth) * 0.5
            let smallCover = CGRect(
                x: lyricsLeft + 24,
                y: destination.minY + safeArea.top + PlayerTopChrome.topPadding + PlayerTopChrome.rowHeight + 4,
                width: 50,
                height: 50
            )
            let titleRect = CGRect(
                x: smallCover.maxX + 14,
                y: smallCover.minY + 6,
                width: max(80, metrics.lyricsMaxWidth - 134),
                height: 38
            )
            return PlayerTargetGeometry(
                viewport: destination.size,
                layout: layout,
                coverRect: smallCover,
                coverCornerRadius: 14,
                titleRect: titleRect,
                titleFontSize: 16.5
            )
        }

        let alignedLeft = safeOriginX + (metrics.contentContainerWidth - metrics.alignedWidth) * 0.5
        let coverTop = destination.minY + safeArea.top + PlayerTopChrome.topPadding + PlayerTopChrome.rowHeight + max(4, (max(metrics.coverSize + 36, metrics.stageHeight) - metrics.coverSize) * 0.5)
        let coverRect = CGRect(
            x: destination.midX - metrics.coverSize * 0.5,
            y: coverTop,
            width: metrics.coverSize,
            height: metrics.coverSize
        )
        let titleTop = destination.maxY - safeArea.bottom - 8 - bottomPanelHeight - 62
        let titleRect = CGRect(
            x: alignedLeft,
            y: titleTop,
            width: max(80, metrics.alignedWidth - 46),
            height: 48
        )
        return PlayerTargetGeometry(
            viewport: destination.size,
            layout: layout,
            coverRect: coverRect,
            coverCornerRadius: 22,
            titleRect: titleRect,
            titleFontSize: 21
        )
    }
}

/// 竖屏与窄分屏统一度量（iPhone 竖屏、iPad 竖屏、iPad 窄分屏共用，防止平板横向拉得过宽）。
struct PlayerPortraitLayoutMetrics {
    let sideMargin: CGFloat = 28
    let contentContainerWidth: CGFloat
    let usableWidth: CGFloat
    let alignedWidth: CGFloat
    let lyricsMaxWidth: CGFloat
    let stageHeight: CGFloat
    let coverSize: CGFloat
    let galleryCardSize: CGFloat

    init(size: CGSize, safeArea: EdgeInsets, bottomPanelHeight: CGFloat) {
        contentContainerWidth = max(1, size.width - safeArea.leading - safeArea.trailing)
        usableWidth = max(180, contentContainerWidth - sideMargin * 2)
        alignedWidth = min(460, usableWidth)
        lyricsMaxWidth = min(640, usableWidth)
        stageHeight = max(200, size.height - safeArea.top - safeArea.bottom - 48 - bottomPanelHeight - 74)
        coverSize = min(alignedWidth, max(180, stageHeight - 12))
        galleryCardSize = min(coverSize * 0.92, usableWidth * 0.78)
    }
}

/// 横屏封面靠上、控制区靠下，按窗口可用高度分配两栏及播控空间。
struct PlayerWideLayoutMetrics {
    static let footerHeight: CGFloat = 44
    static let footerSpacing: CGFloat = 8

    let stageTopInset: CGFloat
    let usableHeight: CGFloat
    let coverSize: CGFloat
    let leftColumnWidth: CGFloat
    let gap: CGFloat
    let lyricsWidth: CGFloat
    let contentWidth: CGFloat
    let minimumCoverGap: CGFloat
    let controlsHeightEstimate: CGFloat
    let roomyControls: Bool
    let coverCornerRadius: CGFloat = 18
    let titleFontSize: CGFloat
    let artistFontSize: CGFloat

    init(size: CGSize) {
        let stageWidth = min(1080, max(1, size.width - 72))
        stageTopInset = min(10, max(4, size.height * 0.012))
        usableHeight = max(1, size.height - Self.footerHeight - Self.footerSpacing - stageTopInset)
        roomyControls = size.width >= 960 && usableHeight >= 580
        minimumCoverGap = roomyControls ? 22 : 12
        controlsHeightEstimate = roomyControls ? 230 : 216
        titleFontSize = roomyControls ? 20 : 19
        artistFontSize = roomyControls ? 16 : 14.5
        let availableCoverHeight = max(56, usableHeight - controlsHeightEstimate - minimumCoverGap)
        let maxCoverWidth = min(416, stageWidth * 0.40)
        coverSize = min(maxCoverWidth, availableCoverHeight)
        leftColumnWidth = max(coverSize, min(280, maxCoverWidth))
        gap = min(72, max(28, stageWidth * 0.065))
        lyricsWidth = min(560, max(180, stageWidth - leftColumnWidth - gap))
        contentWidth = leftColumnWidth + gap + lyricsWidth
    }
}

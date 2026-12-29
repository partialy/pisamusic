import CoreGraphics
import SwiftUI

/// 迷你播放器在宿主窗口坐标空间中的静止几何快照。
struct PlayerAnchorGeometry: Equatable {
    var containerRect: CGRect
    var coverRect: CGRect
    var titleRect: CGRect
    var controlsRect: CGRect
    var cornerRadius: CGFloat
    var coverCornerRadius: CGFloat
    var initialPressScale: CGFloat = 1.0

    func offsetBy(dx: CGFloat, dy: CGFloat) -> PlayerAnchorGeometry {
        var shifted = self
        shifted.containerRect = containerRect.offsetBy(dx: dx, dy: dy)
        shifted.coverRect = coverRect.offsetBy(dx: dx, dy: dy)
        shifted.titleRect = titleRect.offsetBy(dx: dx, dy: dy)
        shifted.controlsRect = controlsRect.offsetBy(dx: dx, dy: dy)
        return shifted
    }

    static func fallback(in size: CGSize, safeArea: EdgeInsets, compact: Bool) -> PlayerAnchorGeometry {
        let width = min(compact ? 460 : 520, max(1, size.width - (compact ? 32 : 48)))
        let height: CGFloat = 58
        let bottomOffset: CGFloat = compact ? (60 + safeArea.bottom) : (12 + safeArea.bottom)
        let x = (size.width - width) * 0.5
        let y = max(0, size.height - bottomOffset - height)
        let container = CGRect(x: x, y: y, width: width, height: height)
        let cover = CGRect(x: x + 10, y: y + 8, width: 42, height: 42)
        let controls = CGRect(x: container.maxX - 96, y: y + 7, width: 88, height: 44)
        let title = CGRect(x: cover.maxX + 11, y: y + 12, width: max(40, controls.minX - cover.maxX - 18), height: 34)
        return PlayerAnchorGeometry(
            containerRect: container,
            coverRect: cover,
            titleRect: title,
            controlsRect: controls,
            cornerRadius: height * 0.5,
            coverCornerRadius: 12
        )
    }
}

/// 展开播放页在宿主窗口坐标空间中的静止目标快照。
struct PlayerTargetGeometry: Equatable {
    enum Layout: Equatable {
        case cover
        case lyrics
        case wide(lyricsExpanded: Bool)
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
        if case .wide(let lyricsExpanded) = layout {
            let safeW = max(1, destination.width - safeArea.leading - safeArea.trailing)
            let bodyHeight = max(1, destination.height - safeArea.top - safeArea.bottom - 52)
            let metrics = PlayerWideLayoutMetrics(size: CGSize(width: safeW, height: bodyHeight))
            let columnsWidth = lyricsExpanded ? metrics.contentWidth : metrics.leftColumnWidth
            let originX = destination.minX + safeArea.leading + (safeW - columnsWidth) * 0.5
            let centerY = destination.minY + safeArea.top + 44 + max(0, bodyHeight - 52) * 0.5
            let totalLeftHeight = metrics.coverSize + PlayerWideLayoutMetrics.controlsHeightEstimate
            let coverY = centerY - totalLeftHeight * 0.5
            return PlayerTargetGeometry(
                viewport: destination.size,
                layout: layout,
                coverRect: CGRect(
                    x: originX + (metrics.leftColumnWidth - metrics.coverSize) * 0.5,
                    y: coverY,
                    width: metrics.coverSize,
                    height: metrics.coverSize
                ),
                coverCornerRadius: 22,
                titleRect: CGRect(
                    x: originX,
                    y: coverY + metrics.coverSize + 16,
                    width: max(80, metrics.leftColumnWidth - 46),
                    height: 44
                ),
                titleFontSize: 19
            )
        }

        let metrics = PlayerPortraitLayoutMetrics(
            size: destination.size,
            safeArea: safeArea,
            bottomPanelHeight: bottomPanelHeight
        )
        let safeOriginX = destination.minX + safeArea.leading

        if layout == .lyrics {
            let lyricsLeft = safeOriginX + (metrics.contentContainerWidth - metrics.lyricsMaxWidth) * 0.5
            let smallCover = CGRect(
                x: lyricsLeft + 24,
                y: destination.minY + safeArea.top + 48,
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
        let coverTop = destination.minY + safeArea.top + 44 + max(4, (max(metrics.coverSize + 36, metrics.stageHeight) - metrics.coverSize) * 0.5)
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

/// 大屏横屏（iPad 横屏与宽分屏）黄金比例双栏度量：左栏封面与右侧歌词上限约束并整体居中。
struct PlayerWideLayoutMetrics {
    static let controlsHeightEstimate: CGFloat = 224

    let usableHeight: CGFloat
    let coverSize: CGFloat
    let leftColumnWidth: CGFloat
    let gap: CGFloat
    let lyricsWidth: CGFloat
    let contentWidth: CGFloat

    init(size: CGSize) {
        let stageWidth = min(1080, max(1, size.width - 72))
        usableHeight = max(1, size.height - 60)
        coverSize = min(400, max(180, min(stageWidth * 0.40, usableHeight - Self.controlsHeightEstimate)))
        leftColumnWidth = max(coverSize, min(400, stageWidth * 0.40))
        gap = min(72, max(36, stageWidth * 0.068))
        lyricsWidth = min(560, max(260, stageWidth - leftColumnWidth - gap))
        contentWidth = leftColumnWidth + gap + lyricsWidth
    }
}

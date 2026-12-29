import SwiftUI

/// 依据实际窗口（包含 iPhone 预览逻辑视口）计算首页横滑网格尺寸。
struct HomeRecommendationLayout {
    let viewportSize: CGSize
    let isRegularWidth: Bool
    let isAccessibilitySize: Bool

    var playlistRows: Int {
        isAccessibilitySize || (isLandscape && viewport.height < 500) ? 1 : 2
    }

    var songRows: Int {
        if isAccessibilitySize { return 2 }
        return isLandscape ? 3 : 6
    }

    var playlistWidth: CGFloat {
        let fraction: CGFloat = isAccessibilitySize ? 0.48 : 0.30
        return min(136 * (isAccessibilitySize ? 1.5 : 1), contentWidth * fraction)
    }

    var songWidth: CGFloat {
        if isAccessibilitySize { return contentWidth * 0.94 }
        return min(340, contentWidth * 0.90)
    }

    private var viewport: CGSize {
        viewportSize.width > 0 && viewportSize.height > 0 ? viewportSize : PhoneLayoutPreview.size
    }

    private var isLandscape: Bool { viewport.width > viewport.height }

    private var contentWidth: CGFloat {
        let padding: CGFloat = isRegularWidth ? 56 : 32
        return min(1120, max(1, viewport.width - padding))
    }
}

import SwiftUI

/// 我的页面根据实际内容宽度选择横向概览和歌单网格列数。
struct LibraryDashboardLayout {
    let viewportWidth: CGFloat
    let isRegularWidth: Bool
    let isAccessibilitySize: Bool

    private var width: CGFloat { viewportWidth > 0 ? viewportWidth : PhoneLayoutPreview.size.width }

    var horizontalPadding: CGFloat { isRegularWidth ? 36 : 16 }
    var contentWidth: CGFloat { min(1120, max(1, width - horizontalPadding * 2)) }
    var isWide: Bool { contentWidth >= 740 && !isAccessibilitySize }
    var playlistColumnCount: Int {
        if isAccessibilitySize { return 1 }
        return max(2, min(5, Int((contentWidth + 14) / 175)))
    }
}

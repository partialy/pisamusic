import SwiftUI

/// 挂在原生 Tab 的内容列底部，随系统侧栏展开和收起调整可用空间。
struct TabletMiniPlayerDock: View {
    var body: some View {
        GeometryReader { proxy in
            let availableWidth = max(1, proxy.size.width - 2 * MiniPlayerLayout.overlaySideMargin)
            let layout = MiniPlayerLayout.overlay(availableWidth: availableWidth)
            FloatingMiniPlayerCard(layout: layout)
                .id(layout)
                .frame(width: min(layout.maxWidth, availableWidth))
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
        }
        .frame(height: MiniPlayerLayout.tablet.height)
        .padding(.bottom, MiniPlayerLayout.overlayBottomMargin)
    }
}

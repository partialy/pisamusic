import SwiftUI

/// 迷你播放器与导航为两个独立浮动卡片，支持原生液态玻璃和无 Metal 磨砂降级。
struct FloatingBottomNavigation: View {
    var body: some View {
        VStack(spacing: 8) {
            FloatingMiniPlayerCard()
            FloatingTabBar()
        }
        .padding(.horizontal, 16)
        .padding(.bottom, 4)
        .frame(maxWidth: 460)
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .contain)
    }
}

extension EnvironmentValues {
    @Entry var dockScrollMargin: CGFloat = 76
}

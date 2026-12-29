import SwiftUI
import UIKit

enum PlayerPresentationHostCoordinateSpace {
    static let name = "PisaPlayerPresentationHost"
    nonisolated static let expandedName = "PisaExpandedPlayer"
}

/// 窗口级播放器宿主：建立统一命名坐标空间，叠放单组件连续果冻形变层。
struct PlayerPresentationHost<Content: View>: View {
    @Environment(PlayerPresentationCoordinator.self) private var presentation
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.isPhoneLayoutPreview) private var isPhoneLayoutPreview
    @ViewBuilder var content: () -> Content

    var body: some View {
        ZStack {
            content()
                .padding(.top, isPhoneLayoutPreview ? PhoneLayoutPreview.safeArea.top : 0)
                .safeAreaPadding(.bottom, isPhoneLayoutPreview ? PhoneLayoutPreview.safeArea.bottom : 0)
                .allowsHitTesting(!presentation.isActive)
                .accessibilityHidden(presentation.isActive)

            GeometryReader { proxy in
                let windowSafeArea = isPhoneLayoutPreview ? PhoneLayoutPreview.safeArea : proxy.safeAreaInsets
                let safe = playerSafeArea(windowSafeArea)
                let origin = proxy.frame(in: .named(PlayerPresentationHostCoordinateSpace.name)).origin
                let destinationSize = isPhoneLayoutPreview
                    ? PhoneLayoutPreview.size
                    : CGSize(
                        width: proxy.size.width + windowSafeArea.leading + windowSafeArea.trailing,
                        height: proxy.size.height + windowSafeArea.top + windowSafeArea.bottom
                    )
                let destination = CGRect(origin: .zero, size: destinationSize)
                let compact = UIDevice.current.userInterfaceIdiom == .phone || horizontalSizeClass == .compact
                // 迷你条量测在宿主坐标系，形变绘制在忽略安全区的覆盖层本地坐标系。
                let source = presentation.anchorGeometry?.offsetBy(dx: -origin.x, dy: -origin.y)
                    ?? PlayerAnchorGeometry.fallback(in: destination.size, safeArea: safe, compact: compact)

                PlayerTransitionOverlay(
                    anchor: source,
                    destination: destination,
                    safeArea: safe
                )
            }
            .ignoresSafeArea()
            .allowsHitTesting(presentation.isActive)
            .accessibilityHidden(!presentation.isActive)
        }
        .coordinateSpace(name: PlayerPresentationHostCoordinateSpace.name)
    }

    private func playerSafeArea(_ safeArea: EdgeInsets) -> EdgeInsets {
        guard UIDevice.current.userInterfaceIdiom == .pad, !isPhoneLayoutPreview else { return safeArea }
        var result = safeArea
        // 避开 iPadOS 窗口标题栏的系统拖动区域，避免收起手势被移动窗口接管。
        result.top = max(safeArea.top, 60)
        return result
    }
}

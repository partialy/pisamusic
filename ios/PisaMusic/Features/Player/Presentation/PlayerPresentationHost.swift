import SwiftUI
import UIKit

enum PlayerPresentationHostCoordinateSpace {
    static let name = "PisaPlayerPresentationHost"
    nonisolated static let expandedName = "PisaExpandedPlayer"
}

/// 窗口级播放器宿主：建立统一命名坐标空间，按设备叠放播放页过渡层。
struct PlayerPresentationHost<Content: View>: View {
    @Environment(PlayerPresentationCoordinator.self) private var presentation
    @Environment(AppRouter.self) private var router
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.isPhoneLayoutPreview) private var isPhoneLayoutPreview
    @ViewBuilder var content: () -> Content

    var body: some View {
        ZStack {
            content()
                .safeAreaPadding(.top, isPhoneLayoutPreview ? PhoneLayoutPreview.safeArea.top : 0)
                .safeAreaPadding(.bottom, isPhoneLayoutPreview ? PhoneLayoutPreview.safeArea.bottom : 0)
                .allowsHitTesting(!presentation.isActive)
                .accessibilityHidden(presentation.isActive)

            GeometryReader { safeProxy in
                // 外层保留真实安全区，内层单独扩展到完整窗口。
                let windowSafeArea = isPhoneLayoutPreview ? PhoneLayoutPreview.safeArea : safeProxy.safeAreaInsets
                let safe = playerSafeArea(windowSafeArea)

                GeometryReader { fullProxy in
                    let origin = fullProxy.frame(in: .named(PlayerPresentationHostCoordinateSpace.name)).origin
                    let destinationSize = isPhoneLayoutPreview ? PhoneLayoutPreview.size : fullProxy.size
                    let destination = CGRect(origin: .zero, size: destinationSize)
                    if presentation.style == .slide {
                        TabletPlayerSlideOverlay(destination: destination, safeArea: safe)
                    } else {
                        let usesNativeAccessory = isPhoneLayoutPreview
                            || UIDevice.current.userInterfaceIdiom == .phone || horizontalSizeClass == .compact
                        let source = presentation.anchorGeometry?.offsetBy(dx: -origin.x, dy: -origin.y)
                            ?? PlayerAnchorGeometry.fallback(
                                in: destination.size,
                                safeArea: safe,
                                usesNativeAccessory: usesNativeAccessory,
                                compactNavigationHidden: router.hidesCompactNavigation
                            )

                        PlayerTransitionOverlay(
                            anchor: source,
                            destination: destination,
                            safeArea: safe
                        )
                    }
                }
                .ignoresSafeArea()
            }
            .allowsHitTesting(presentation.isActive)
            .accessibilityHidden(!presentation.isActive)
        }
        .coordinateSpace(name: PlayerPresentationHostCoordinateSpace.name)
    }

    private func playerSafeArea(_ safeArea: EdgeInsets) -> EdgeInsets {
        guard UIDevice.current.userInterfaceIdiom == .pad, !isPhoneLayoutPreview else { return safeArea }
        var result = safeArea
        // 把手紧贴安全区下缘，实际触控区域由播放器上方控件向下扩展。
        result.top = max(safeArea.top, 28)
        return result
    }
}

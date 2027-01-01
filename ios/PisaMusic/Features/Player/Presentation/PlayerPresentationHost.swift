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
                let safe = isPhoneLayoutPreview ? PhoneLayoutPreview.safeArea : proxy.safeAreaInsets
                let destinationSize = isPhoneLayoutPreview
                    ? PhoneLayoutPreview.size
                    : CGSize(
                        width: proxy.size.width + safe.leading + safe.trailing,
                        height: proxy.size.height + safe.top + safe.bottom
                    )
                let destination = CGRect(origin: .zero, size: destinationSize)
                let compact = UIDevice.current.userInterfaceIdiom == .phone || horizontalSizeClass == .compact
                let source = presentation.anchorGeometry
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
}

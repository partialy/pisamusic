import SwiftUI

struct MiniPlayerAnchorKey: PreferenceKey {
    static var defaultValue: Anchor<CGRect>? { nil }

    static func reduce(value: inout Anchor<CGRect>?, nextValue: () -> Anchor<CGRect>?) {
        value = nextValue() ?? value
    }
}

/// 让底部播放器和大播放器处于同一坐标空间，支持可逆的几何过渡。
struct PlayerPresentationHost<Content: View>: View {
    @Environment(PlayerPresentationCoordinator.self) private var presentation
    @ViewBuilder var content: () -> Content

    var body: some View {
        content()
            .allowsHitTesting(!presentation.isActive)
            .accessibilityHidden(presentation.isActive)
            .overlayPreferenceValue(MiniPlayerAnchorKey.self) { anchor in
                GeometryReader { proxy in
                    let source = anchor.map { proxy[$0] } ?? fallbackFrame(in: proxy.size)
                    let safe = proxy.safeAreaInsets
                    let destination = CGRect(
                        x: -safe.leading,
                        y: -safe.top,
                        width: proxy.size.width + safe.leading + safe.trailing,
                        height: proxy.size.height + safe.top + safe.bottom
                    )
                    PlayerTransitionOverlay(source: source, destination: destination, safeArea: safe)
                }
                .allowsHitTesting(presentation.isActive)
                .accessibilityHidden(!presentation.isActive)
            }
    }

    private func fallbackFrame(in size: CGSize) -> CGRect {
        let width = min(460, max(1, size.width - 32))
        return CGRect(x: (size.width - width) / 2, y: max(0, size.height - 128), width: width, height: 58)
    }
}

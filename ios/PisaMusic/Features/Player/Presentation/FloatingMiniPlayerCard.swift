import SwiftUI

struct FloatingMiniPlayerCard: View {
    var layout: MiniPlayerLayout = .compact
    var usesNativeAccessory = false
    @Environment(PlaybackStore.self) private var playback
    @Environment(PlayerPresentationCoordinator.self) private var presentation
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var isPressingOpenArea = false
    @State private var containerRect: CGRect = .zero
    @State private var coverRect: CGRect = .zero
    @State private var titleRect: CGRect = .zero
    @State private var controlsRect: CGRect = .zero

    private let pressScale: CGFloat = 0.968

    var body: some View {
        card
            .scaleEffect(isPressingOpenArea && !presentation.hidesMiniPlayer ? pressScale : 1.0)
            .animation(.spring(response: 0.22, dampingFraction: 0.72), value: isPressingOpenArea)
            .onGeometryChange(for: CGRect.self) { proxy in
                proxy.frame(in: .named(PlayerPresentationHostCoordinateSpace.name))
            } action: { rect in
                containerRect = rect
                publishAnchor()
            }
            .opacity(presentation.hidesMiniPlayer ? 0 : 1)
            .allowsHitTesting(!presentation.hidesMiniPlayer)
            .accessibilityHidden(presentation.hidesMiniPlayer)
    }

    @ViewBuilder
    private var card: some View {
        if usesNativeAccessory && GlassRenderingSupport.hasLiquidGlassGPU {
            miniPlayer
        } else {
            miniPlayer
                .nativeGlassSurface(in: Capsule(), interactive: true, fallbackFill: PisaTheme.canvas.opacity(0.72))
        }
    }

    private var miniPlayer: some View {
        MiniPlayerView(
            playback: playback,
            layout: layout,
            openPlayer: {
                publishAnchor()
                presentation.present(pressScale: pressScale, reduceMotion: reduceMotion)
            },
            onOpenPressedChanged: { pressed in
                isPressingOpenArea = pressed
            },
            onCoverFrame: { rect in
                coverRect = rect
                publishAnchor()
            },
            onTitleFrame: { rect in
                titleRect = rect
                publishAnchor()
            },
            onControlsFrame: { rect in
                controlsRect = rect
                publishAnchor()
            },
            onMoreAction: { action in
                publishAnchor()
                presentation.present(reduceMotion: reduceMotion, moreAction: action)
            }
        )
    }

    private func publishAnchor() {
        guard containerRect.width > 10, containerRect.height > 10 else { return }
        var anchor = PlayerAnchorGeometry.estimated(in: containerRect, layout: layout)
        if coverRect.width > 1 { anchor.coverRect = coverRect }
        if controlsRect.width > 1 { anchor.controlsRect = controlsRect }
        if titleRect.width > 1 { anchor.titleRect = titleRect }
        presentation.anchorGeometry = anchor
    }
}

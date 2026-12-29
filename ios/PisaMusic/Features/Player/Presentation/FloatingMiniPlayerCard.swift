import SwiftUI

struct FloatingMiniPlayerCard: View {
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
            showInlineArtist: true,
            openPlayer: {
                publishAnchor(initialPressScale: pressScale)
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
            }
        )
    }

    private func publishAnchor(initialPressScale: CGFloat = 1.0) {
        guard containerRect.width > 10, containerRect.height > 10 else { return }
        let safeCover = coverRect.width > 1 ? coverRect : CGRect(x: containerRect.minX + 10, y: containerRect.minY + 8, width: 42, height: 42)
        let safeControls = controlsRect.width > 1 ? controlsRect : CGRect(x: containerRect.maxX - 92, y: containerRect.minY + 8, width: 84, height: 42)
        let safeTitle = titleRect.width > 1 ? titleRect : CGRect(x: safeCover.maxX + 11, y: containerRect.minY + 12, width: max(40, safeControls.minX - safeCover.maxX - 18), height: 34)
        presentation.anchorGeometry = PlayerAnchorGeometry(
            containerRect: containerRect,
            coverRect: safeCover,
            titleRect: safeTitle,
            controlsRect: safeControls,
            cornerRadius: containerRect.height * 0.5,
            coverCornerRadius: 12,
            initialPressScale: initialPressScale
        )
    }
}

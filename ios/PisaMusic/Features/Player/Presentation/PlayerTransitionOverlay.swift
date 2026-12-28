import SwiftUI

struct PlayerTransitionOverlay: View {
    let source: CGRect
    let destination: CGRect
    let safeArea: EdgeInsets
    @Environment(PlayerPresentationCoordinator.self) private var presentation
    @Environment(PlaybackStore.self) private var playback
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var isDragging = false

    var body: some View {
        let progress = presentation.progress
        let alpha = Double(progress)
        let frame = interpolatedFrame(progress)
        let cornerRadius = 29 * (1 - progress)

        ZStack {
            Color.black
                .opacity(presentation.isActive ? 0.16 * alpha : 0)
                .ignoresSafeArea()
                .allowsHitTesting(false)

            ZStack {
                RoundedRectangle(cornerRadius: cornerRadius)
                    .fill(PisaTheme.canvas)
                    .opacity(alpha)

                if presentation.isActive {
                    NowPlayingView(safeArea: safeArea) {
                        presentation.dismiss(reduceMotion: reduceMotion)
                    }
                    .frame(width: destination.width, height: destination.height)
                    .opacity(min(1, alpha * 1.8))
                }

                MiniPlayerView(playback: playback, openPlayer: {})
                    .frame(width: source.width, height: source.height)
                    .opacity(max(0, 1 - alpha * 4))
                    .allowsHitTesting(false)
                    .accessibilityHidden(true)
            }
            .frame(width: frame.width, height: frame.height)
            .background {
                Color.clear
                    .nativeGlassSurface(in: RoundedRectangle(cornerRadius: cornerRadius))
                    .opacity(max(0, 1 - alpha * 2))
            }
            .clipShape(RoundedRectangle(cornerRadius: cornerRadius))
            .position(x: frame.midX, y: frame.midY)
            .opacity(presentation.isActive ? 1 : 0)
            .simultaneousGesture(dismissGesture)
        }
    }

    private var dismissGesture: some Gesture {
        DragGesture(minimumDistance: 10, coordinateSpace: .global)
            .onChanged { value in
                let vertical = value.translation.height
                guard isDragging || (presentation.progress == 1 && vertical > abs(value.translation.width) && vertical > 0) else { return }
                isDragging = true
                let travel = max(destination.height - source.height, 1)
                presentation.drag(to: 1 - max(0, vertical) / travel)
            }
            .onEnded { value in
                guard isDragging else { return }
                isDragging = false
                if value.translation.height > 120 || value.predictedEndTranslation.height > 240 {
                    presentation.dismiss(reduceMotion: reduceMotion)
                } else {
                    presentation.restore(reduceMotion: reduceMotion)
                }
            }
    }

    private func interpolatedFrame(_ progress: CGFloat) -> CGRect {
        func interpolate(_ start: CGFloat, _ end: CGFloat) -> CGFloat {
            start + (end - start) * progress
        }

        return CGRect(
            x: interpolate(source.minX, destination.minX),
            y: interpolate(source.minY, destination.minY),
            width: max(1, interpolate(source.width, destination.width)),
            height: max(1, interpolate(source.height, destination.height))
        )
    }
}

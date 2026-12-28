import SwiftUI

struct FloatingMiniPlayerCard: View {
    @Environment(PlaybackStore.self) private var playback
    @Environment(PlayerPresentationCoordinator.self) private var presentation
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        MiniPlayerView(playback: playback) {
            presentation.present(reduceMotion: reduceMotion)
        }
        .nativeGlassSurface(in: Capsule())
        .anchorPreference(key: MiniPlayerAnchorKey.self, value: .bounds) { $0 }
        .opacity(presentation.isActive ? 0 : 1)
        .accessibilityHidden(presentation.isActive)
    }
}

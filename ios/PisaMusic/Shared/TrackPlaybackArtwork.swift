import SwiftUI

/// 统一曲目列表中的当前歌曲配色与封面播放状态。
struct TrackPlaybackState {
    let isCurrent: Bool
    let isPlaying: Bool

    func color(normal: Color) -> Color {
        isCurrent ? PisaTheme.brand : normal
    }
}

/// 对齐安卓曲目行的半透明封面蒙层与居中三线频谱，暂停保留静止频谱。
struct TrackPlaybackArtwork: View {
    let asset: String
    let cornerRadius: CGFloat
    let state: TrackPlaybackState
    var remoteURL: URL? = nil
    var reference: ArtworkReference? = nil

    var body: some View {
        MusicArtworkView(asset: asset, cornerRadius: cornerRadius, remoteURL: remoteURL, reference: reference)
            .overlay {
                if state.isCurrent {
                    RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                        .fill(.black.opacity(0.4))
                        .allowsHitTesting(false)
                    TrackPlayingSpectrum(isPlaying: state.isPlaying)
                }
            }
            .accessibilityHidden(true)
    }
}

private struct TrackPlayingSpectrum: View {
    let isPlaying: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase

    private let staticRatios: [CGFloat] = [0.46, 0.72, 0.56]
    private let phases = [0.0, 0.33, 0.66]
    private let barHeight: CGFloat = 22

    private var animates: Bool {
        isPlaying && !reduceMotion && scenePhase == .active
    }

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30, paused: !animates)) { context in
            HStack(alignment: .center, spacing: 4) {
                ForEach(phases.indices, id: \.self) { index in
                    Capsule()
                        .fill(.white)
                        .frame(width: 2, height: barHeight * ratio(at: index, date: context.date))
                }
            }
            .frame(width: 18, height: barHeight)
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }

    private func ratio(at index: Int, date: Date) -> CGFloat {
        guard animates else { return staticRatios[index] }
        let cycle = date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 0.7) / 0.7
        let wave = (sin((cycle + phases[index]) * 2 * .pi) + 1) * 0.5
        return 0.36 + 0.52 * CGFloat(wave)
    }
}

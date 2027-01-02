import SwiftUI

/// 类 Apple Music 流光封面动态底盘：基于原生 MeshGradient 与正弦多周期轨道平滑扰动。
struct FlowingCoverBackgroundView: View {
    let assetName: String
    var config: FlowBackgroundConfig = FlowBackgroundConfig()
    var isPaused: Bool = false
    var remoteURL: URL? = nil
    var reference: ArtworkReference? = nil

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @State private var palette: FlowPalette = .fallback

    var body: some View {
        let shouldAnimate = !isPaused && !reduceMotion && scenePhase == .active && config.motionAmplitude > 0
        let candidates = reference?.candidates(size: 240) ?? remoteURL.map { [$0] } ?? []

        TimelineView(.animation(minimumInterval: 1.0 / 30.0, paused: !shouldAnimate)) { context in
            let t = reduceMotion ? 0 : context.date.timeIntervalSinceReferenceDate * config.speedMultiplier
            let amp = Float(config.motionAmplitude) * 0.24
            let points = meshPoints(time: t, amplitude: amp)
            let colors = meshColors(palette: palette, glow: config.glowIntensity)

            ZStack {
                palette.base

                MeshGradient(
                    width: 3,
                    height: 3,
                    points: points,
                    colors: colors,
                    smoothsColors: true
                )
                .scaleEffect(1.08)
                .opacity(0.62 + config.glowIntensity * 0.38)

                // 统一暗化遮罩，防止过亮封面冲淡白色歌词与控件对比度。
                Color.black.opacity(palette.scrimOpacity)
            }
        }
        .ignoresSafeArea()
        .accessibilityHidden(true)
        .task(id: [assetName] + candidates.map(\.absoluteString)) {
            let fallback = CoverColorExtractor.palette(for: assetName)
            applyPalette(fallback)
            if let image = await ArtworkLoader.shared.image(candidates: candidates, size: 240, publicArtwork: reference?.permitsPublicCache == true), !Task.isCancelled {
                applyPalette(CoverColorExtractor.palette(for: image))
            }
        }
    }

    private func applyPalette(_ next: FlowPalette) {
        if reduceMotion { palette = next }
        else { withAnimation(.easeInOut(duration: 1.1)) { palette = next } }
    }

    private func meshPoints(time: TimeInterval, amplitude: Float) -> [SIMD2<Float>] {
        let s1 = Float(sin(time * 0.39))
        let c1 = Float(cos(time * 0.31))
        let s2 = Float(sin(time * 0.47 + 1.3))
        let c2 = Float(cos(time * 0.29 + 0.7))
        let s3 = Float(sin(time * 0.35 + 2.4))
        let c3 = Float(cos(time * 0.41 + 1.9))

        return [
            SIMD2(0.0, 0.0),
            SIMD2(0.5 + amplitude * 0.6 * s1, 0.0),
            SIMD2(1.0, 0.0),

            SIMD2(0.0, 0.5 + amplitude * 0.6 * c2),
            SIMD2(0.5 + amplitude * (0.85 * s2 + 0.25 * c1), 0.5 + amplitude * (0.85 * c3 + 0.25 * s1)),
            SIMD2(1.0, 0.5 + amplitude * 0.6 * s3),

            SIMD2(0.0, 1.0),
            SIMD2(0.5 + amplitude * 0.6 * c1, 1.0),
            SIMD2(1.0, 1.0),
        ]
    }

    private func meshColors(palette: FlowPalette, glow: Double) -> [Color] {
        let b0 = palette.blobs.indices.contains(0) ? palette.blobs[0] : palette.base
        let b1 = palette.blobs.indices.contains(1) ? palette.blobs[1] : palette.base
        let b2 = palette.blobs.indices.contains(2) ? palette.blobs[2] : palette.base
        let b3 = palette.blobs.indices.contains(3) ? palette.blobs[3] : palette.base
        let centerBlend = glow > 0.45 ? b1 : palette.base

        return [
            b0, b1, b0,
            b2, centerBlend, b3,
            palette.base, b3, b2,
        ]
    }
}

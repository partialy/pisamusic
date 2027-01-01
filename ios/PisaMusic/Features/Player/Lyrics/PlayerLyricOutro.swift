import UIKit

/// Android KaraokeOutroRules 的片尾时间窗。
struct PlayerLyricOutro: Equatable {
    let text: String
    let start: Double
    let end: Double

    var line: LyricLine { .init(id: "player-outro", time: start, text: text, endTime: end) }

    static func make(lines: [LyricLine], track: TrackSummary?, format: LyricFormat?) -> Self? {
        guard let track, track.duration.isFinite, track.duration > 0, format != .plain,
            let last = lines.last(where: { !$0.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty })
        else { return nil }

        let artist = track.artist.trimmingCharacters(in: .whitespacesAndNewlines)
        let rawName = track.title.trimmingCharacters(in: .whitespacesAndNewlines)
        let prefix = artist + " - "
        let name = !artist.isEmpty && rawName.hasPrefix(prefix) ? String(rawName.dropFirst(prefix.count)) : rawName
        let text = [name, artist].filter { !$0.isEmpty }.joined(separator: " - ")
        guard !text.isEmpty else { return nil }

        let timed = format == .krc || format == .yrc || format == .qrc || (format == nil && last.words != nil)
        var start = last.time + 4
        if timed {
            let lastVoice = lines.reduce(0.0) { limit, line in
                let sung =
                    line.words?.lazy.filter { !$0.text.trimmingCharacters(in: .whitespaces).isEmpty }
                    .map { $0.start + $0.duration }.max() ?? 0
                return max(limit, sung > line.time ? sung : line.endTime ?? 0)
            }
            if lastVoice > last.time { start = lastVoice }
        }
        guard track.duration - start > 5 else { return nil }
        return .init(text: text, start: start, end: track.duration)
    }

    func erosion(at time: Double) -> Double {
        let duration = max(0.001, end - start)
        let hold = min(1.2, (duration * 220).rounded() / 1000)
        return PlayerLyricMotionMath.clamp((time - start - hold) / max(0.001, duration - hold))
    }
}

/// 结尾保留歌名后从左至右剥离，采样排版后的文字像素，按播放进度推进粒子。
final class PlayerLyricOutroRenderer {
    private struct Particle {
        let x: Double
        let y: Double
        let detach: Double
        let flight: Double
        let dx: Double
        let dy: Double
        let sway: Double
        let size: Double
        let white: Bool
        let phase: Double
    }

    private var particles: [Particle] = []
    private var sampleBounds = CGRect.zero
    private var cacheKey: String?
    private let math = PlayerLyricMotionMath.self

    func draw(
        in context: CGContext, block: LyricCanvasBlock, outro: PlayerLyricOutro,
        time: Double, tint: UIColor, reduceMotion: Bool
    ) {
        let erosion = outro.erosion(at: time)
        if reduceMotion || erosion <= 0.001 {
            let opacity = reduceMotion ? pow(1 - erosion, 3) : 1
            guard opacity > 0.01 else { return }
            drawText(context, block: block, color: LyricCanvasColor.alpha(tint, opacity))
            return
        }

        prepare(block: block, text: outro.text)
        guard !sampleBounds.isEmpty else { return }
        let fade = max(18, block.font.pointSize * 0.65)
        let front = sampleBounds.minX + sampleBounds.width * math.clamp(erosion / 0.62, 0, 1.15)
        if front < sampleBounds.maxX + fade {
            let left = front - fade / 2
            let right = front + fade / 2
            let clear = tint.withAlphaComponent(0)
            for row in block.main {
                row.text.gradient(
                    in: context, x: row.x, baseline: row.baseline,
                    start: left, end: right, colors: [clear, tint])
            }
        }

        let solidTint = tint.withAlphaComponent(1)
        for particle in particles where erosion >= particle.detach {
            let phase = (erosion - particle.detach) / particle.flight
            guard phase < 1 else { continue }
            let tail = math.clamp((phase - 0.25) / 0.75)
            let opacity = math.clamp(phase / 0.08) * (1 - tail * tail) * 0.95
            guard opacity > 0.02 else { continue }
            let ease = phase * phase * (0.45 + 0.55 * phase)
            let x =
                particle.x + particle.dx * ease
                + sin(phase * 2 * .pi + particle.phase) * particle.sway * phase
            let y = particle.y + particle.dy * ease
            let side = max(1, particle.size * (1 - phase * 0.42))
            context.setFillColor((particle.white ? UIColor.white : solidTint).withAlphaComponent(opacity).cgColor)
            context.fill(CGRect(x: x - side / 2, y: y - side / 2, width: side, height: side))
        }
    }

    private func drawText(_ context: CGContext, block: LyricCanvasBlock, color: UIColor) {
        for row in block.main { row.text.draw(in: context, x: row.x, baseline: row.baseline, color: color) }
    }

    private func prepare(block: LyricCanvasBlock, text: String) {
        let key = "\(text)|\(block.font.pointSize)|\(block.main.map { ($0.x, $0.baseline, $0.text.width) })"
        guard key != cacheKey else { return }
        cacheKey = key
        particles.removeAll(keepingCapacity: true)

        guard let left = block.main.map(\.x).min(),
            let right = block.main.map({ $0.x + $0.text.width }).max(), right > left,
            let top = block.main.map({ $0.baseline - block.font.ascender }).min(),
            let bottom = block.main.map({ $0.baseline - block.font.descender }).max()
        else {
            sampleBounds = .zero
            return
        }

        sampleBounds = CGRect(x: left, y: top, width: right - left, height: bottom - top)
        let width = min(1600, max(24, Int((right - left + 16).rounded())))
        let height = min(480, max(20, Int((bottom - top + 12).rounded())))
        let stride = width * 4
        guard
            let sample = CGContext(
                data: nil, width: width, height: height, bitsPerComponent: 8,
                bytesPerRow: stride, space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue),
            let pixels = sample.data?.assumingMemoryBound(to: UInt8.self)
        else { return }
        sample.clear(CGRect(x: 0, y: 0, width: width, height: height))
        sample.translateBy(x: 8 - left, y: Double(height) + top - 6)
        sample.scaleBy(x: 1, y: -1)
        drawText(sample, block: block, color: .white)

        func countHits(step: Int) -> Int {
            var hits = 0
            for y in Swift.stride(from: 0, to: height, by: step) {
                for x in Swift.stride(from: 0, to: width, by: step) where pixels[y * stride + x * 4 + 3] >= 75 {
                    hits += 1
                }
            }
            return hits
        }

        var seed = text.utf16.reduce(UInt64(5381)) { $0 &* 31 &+ UInt64($1) }
        func random() -> Double {
            seed = seed &* 6_364_136_223_846_793_005 &+ 1
            return Double((seed >> 40) & 0xFFFFFF) / 16_777_216
        }
        var step = 2
        while step < 12 && countHits(step: step) > 2400 { step += 1 }
        for y in Swift.stride(from: 0, to: height, by: step) {
            for x in Swift.stride(from: 0, to: width, by: step) where pixels[y * stride + x * 4 + 3] >= 75 {
                let px = left - 8 + Double(x)
                let py = top - 6 + Double(y)
                let ix = math.clamp((px - left) / max(1, right - left))
                particles.append(
                    .init(
                        x: px, y: py, detach: ix * 0.56 + random() * 0.12, flight: 0.24 + random() * 0.08,
                        dx: 40 + random() * 82, dy: -(16 + random() * 54), sway: (random() - 0.5) * 12,
                        size: 1.6 + random() * 1.2, white: random() > 0.75, phase: random() * 2 * .pi))
                if particles.count >= 2400 { return }
            }
        }
    }
}

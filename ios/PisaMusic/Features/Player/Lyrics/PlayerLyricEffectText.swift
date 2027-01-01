import SwiftUI

/// 让系统负责换行和文字塑形，渲染器只处理带时间戳的文字片段。
struct PlayerLyricEffectText: View {
    let line: LyricLine
    let end: TimeInterval
    let font: Font
    let style: PlayerLyricStyle
    let emphasizesLongWords: Bool
    let framesPerSecond: Int
    let animates: Bool
    let position: (Date) -> TimeInterval

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    var preferences = PlayerLyricPreferences()

    var body: some View {
        let parameters = preferences.parameters(for: style)
        let segments = PlayerLyricTiming.segments(for: line, until: end, animatesUntimedLine: style.animatesUntimedLine, revealDuration: parameters.duration)
        if reduceMotion || segments.isEmpty {
            Text(line.text)
                .font(font)
                .foregroundStyle(PlayerLyricStyleParameters.color(parameters.sung))
        } else {
            let text = segments.enumerated().reduce(Text(verbatim: "")) { result, segment in
                let fragment = Text(verbatim: segment.element.text)
                    .customAttribute(WordAttribute(index: segment.offset, timing: segment.element))
                return Text("\(result)\(fragment)")
            }
            .font(font)
            .foregroundColor(PlayerLyricStyleParameters.color(parameters.sung))

            let interval = framesPerSecond > 0 ? 1 / Double(framesPerSecond) : nil
            TimelineView(.animation(minimumInterval: interval, paused: !animates)) { context in
                text.textRenderer(TimedLyricRenderer(
                    time: position(animates ? context.date : .now),
                    lineStart: line.time,
                    segments: segments,
                    style: style,
                    parameters: parameters,
                    emphasizesLongWords: emphasizesLongWords
                ))
            }
            .accessibilityLabel(line.text)
        }
    }
}

private struct WordAttribute: TextAttribute, Sendable {
    let index: Int
    let timing: LyricWordTiming
}

private struct TimedLyricRenderer: TextRenderer {
    let time: TimeInterval
    let lineStart: TimeInterval
    let segments: [LyricWordTiming]
    let style: PlayerLyricStyle
    let parameters: PlayerLyricStyleParameters
    let emphasizesLongWords: Bool

    var displayPadding: EdgeInsets { EdgeInsets(top: 12, leading: 8, bottom: 8, trailing: 8) }

    func draw(layout: Text.Layout, in context: inout GraphicsContext) {
        let lineReveal = PlayerLyricTiming.progress(at: time, start: lineStart, duration: parameters.duration)
        let head = segments.lastIndex(where: { $0.start <= time })
        let current = head.map { segments[$0] }
        let headProgress = current.map { PlayerLyricTiming.progress(at: time, start: $0.start, duration: $0.duration) } ?? 0

        for line in layout {
            var waveCenter: CGFloat?
            for run in line {
                guard let word = run[WordAttribute.self] else {
                    context.draw(run)
                    continue
                }
                let progress = PlayerLyricTiming.progress(at: time, start: word.timing.start, duration: word.timing.duration)
                let pulse = sin(progress * .pi)
                let bounds = run.typographicBounds.rect
                guard bounds.width > 0 else { continue }
                let isSinging = word.index == head && time >= word.timing.start && progress < 1
                var glyph = context
                var lift: CGFloat = 0
                var zoom: CGFloat = 1
                var glow: Color?

                switch style {
                case .standard, .accompanist:
                    lift = CGFloat(sin(lineReveal * .pi)) * CGFloat(parameters.lift)
                    if emphasizesLongWords && isSinging && word.timing.duration >= 1 {
                        zoom += CGFloat(pulse) * 0.09
                        glow = .white.opacity(pulse * 0.6)
                    }
                case .typewriter:
                    if progress == 0 && !isSinging { continue }
                    glyph.draw(run)
                    if isSinging && parameters.cursor {
                        let caret = CGRect(x: bounds.maxX + 1, y: bounds.minY + 4, width: 1.5, height: max(6, bounds.height - 8))
                        glyph.fill(Path(caret), with: .color(PlayerLyricStyleParameters.color(parameters.accent).opacity(0.5 + 0.35 * sin(time * 10))))
                    }
                    continue
                case .ink:
                    lift = CGFloat(pulse * parameters.lift)
                    if isSinging { glow = PlayerLyricStyleParameters.color(parameters.accent).opacity(pulse * 0.55) }
                case .bounce:
                    lift = CGFloat(pulse * parameters.lift)
                    zoom += CGFloat(pulse * (parameters.scale - 1))
                case .spotlight:
                    if lineReveal < 1 {
                        glyph.addFilter(.blur(radius: CGFloat((1 - lineReveal) * parameters.blur)))
                    }
                    if isSinging { glow = PlayerLyricStyleParameters.color(parameters.glow); zoom += CGFloat(pulse * (parameters.scale - 1)) }
                case .neon:
                    if isSinging { glow = PlayerLyricStyleParameters.color(parameters.glow).opacity(0.65) }
                case .ocean:
                    if parameters.sway, let head, headProgress < 1 {
                        let distance = min(2, abs(Double(word.index - head) - headProgress))
                        lift = CGFloat((1 + cos(distance * .pi / 2)) * parameters.lift / 2) * CGFloat(sin(headProgress * .pi))
                    }
                    if isSinging {
                        let portion = CGFloat(run.layoutDirection == .rightToLeft ? 1 - progress : progress)
                        waveCenter = bounds.minX + bounds.width * portion
                    }
                }

                if style == .accompanist {
                    if parameters.additive { glyph.blendMode = .plusLighter }
                    if parameters.blur > 0 && isSinging { glyph.addFilter(.blur(radius: parameters.blur)) }
                }
                glyph.translateBy(x: bounds.midX, y: bounds.midY - lift)
                glyph.scaleBy(x: zoom, y: zoom)
                glyph.translateBy(x: -bounds.midX, y: -bounds.midY)
                if let glow {
                    glyph.addFilter(.shadow(color: glow, radius: 5))
                }
                drawSweep(run, in: glyph, bounds: bounds, progress: progress, isSinging: isSinging)
            }
            if parameters.waveLine, let waveCenter {
                drawOceanWave(in: context, bounds: line.typographicBounds.rect, center: waveCenter, strength: sin(headProgress * .pi))
            }
        }
    }

    private func drawOceanWave(in context: GraphicsContext, bounds: CGRect, center: CGFloat, strength: Double) {
        let left = max(bounds.minX, center - 24)
        let right = min(bounds.maxX, center + 24)
        guard right > left else { return }
        let wave = Path { path in
            for step in 0...16 {
                let x = left + (right - left) * CGFloat(step) / 16
                let distance = Double(x - center) / 24
                let y = bounds.maxY + 3 - CGFloat(cos(distance * .pi / 2) * strength) * 3
                let point = CGPoint(x: x, y: y)
                if step == 0 { path.move(to: point) } else { path.addLine(to: point) }
            }
        }
        context.stroke(wave, with: .color(PlayerLyricStyleParameters.color(parameters.accent).opacity(strength * 0.65)), lineWidth: 1)
    }

    private func drawSweep(
        _ run: Text.Layout.Run,
        in context: GraphicsContext,
        bounds: CGRect,
        progress: Double,
        isSinging: Bool
    ) {
        if progress >= 1 {
            context.draw(run)
            return
        }
        if progress <= 0 {
            paint(run, in: context, bounds: bounds, color: PlayerLyricStyleParameters.color(parameters.unlit))
            return
        }

        let direction: CGFloat = run.layoutDirection == .rightToLeft ? -1 : 1
        let leading = direction == 1 ? bounds.minX : bounds.maxX
        let front = leading + direction * bounds.width * CGFloat(progress)
        let feather = min(CGFloat(parameters.feather), bounds.width * 0.6)
        let gradient = Gradient(colors: sweepColors(isSinging: isSinging))
        let shading = GraphicsContext.Shading.linearGradient(
            gradient,
            startPoint: CGPoint(x: front - direction * feather * 0.5, y: bounds.midY),
            endPoint: CGPoint(x: front + direction * feather * 0.5, y: bounds.midY)
        )
        context.drawLayer { layer in
            layer.draw(run)
            layer.blendMode = .sourceIn
            layer.fill(Path(bounds.insetBy(dx: -4, dy: -4)), with: shading)
        }
    }

    private func paint(_ run: Text.Layout.Run, in context: GraphicsContext, bounds: CGRect, color: Color) {
        context.drawLayer { layer in
            layer.draw(run)
            layer.blendMode = .sourceIn
            layer.fill(Path(bounds.insetBy(dx: -4, dy: -4)), with: .color(color))
        }
    }

    private func sweepColors(isSinging: Bool) -> [Color] {
        let pending = PlayerLyricStyleParameters.color(parameters.unlit)
        let sung = PlayerLyricStyleParameters.color(parameters.sung)
        let accent = PlayerLyricStyleParameters.color(parameters.accent)
        switch style {
        case .ink, .bounce, .spotlight, .ocean: return [sung, accent, pending]
        case .neon:
            let phase = (sin(time * parameters.flowSpeed * 3) + 1) / 2
            return [sung, accent.opacity(0.5 + 0.5 * phase), PlayerLyricStyleParameters.color(parameters.glow), pending]
        default: return [sung, pending]
        }
    }
}

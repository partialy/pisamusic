import CoreText
import UIKit

/// Android 歌词渲染器的时间、扫光、色层及位移公式移植至 CoreGraphics。
final class PlayerLyricCanvasRenderer {
    private let math = PlayerLyricMotionMath.self
    private func color(_ value: Int) -> UIColor { LyricCanvasColor.color(value) }
    private func alpha(_ color: UIColor, _ value: Double) -> UIColor { LyricCanvasColor.alpha(color, value) }

    func draw(
        context: CGContext, layout: LyricCanvasEffectLayout, line: LyricLine, end: Double,
        time: Double, style: PlayerLyricCanvasStyle
    ) {
        let p = style.parameters
        let wordMode = style.wordTiming && line.words?.isEmpty == false
        let elapsed = max(0, time - line.time)
        guard !style.reduceMotion else {
            for row in layout.rows {
                row.row.text.draw(in: context, x: row.row.x, baseline: row.row.baseline, color: style.highlightColor)
            }
            return
        }
        switch style.style {
        case .standard, .accompanist:
            drawDefault(context, layout, time, wordMode, style)
        case .typewriter:
            drawTypewriter(context, layout, time, elapsed, wordMode, p)
        case .ink:
            drawInk(context, layout, time, elapsed, wordMode, p)
        case .bounce:
            drawBounce(context, layout, time, elapsed, wordMode, p)
        case .spotlight:
            drawSpotlight(context, layout, time, elapsed, wordMode, p)
        case .neon:
            drawNeon(context, layout, time, elapsed, wordMode, p)
        case .ocean:
            drawOcean(context, layout, time, elapsed, wordMode, p, padding: style.horizontalPadding)
        }
    }

    private func drawDefault(
        _ context: CGContext, _ layout: LyricCanvasEffectLayout, _ time: Double, _ timed: Bool,
        _ style: PlayerLyricCanvasStyle
    ) {
        let sung = style.highlightColor
        let base = style.accompanist ? alpha(sung, 110 / 255) : UIColor(white: 215 / 255, alpha: 110 / 255)
        let maximumLift: Double = 1.5
        for row in layout.rows {
            let glyphs = row.glyphs
            guard timed, let first = glyphs.first, let last = glyphs.last else {
                row.row.text.draw(in: context, x: row.row.x, baseline: row.row.baseline, color: sung)
                continue
            }
            let rowEnd = glyphs.map(\.end).max() ?? last.end
            if time <= first.start {
                row.row.text.draw(in: context, x: row.row.x, baseline: row.row.baseline, color: base)
                continue
            }
            if time >= rowEnd + 0.75 {
                row.row.text.draw(in: context, x: row.row.x, baseline: row.row.baseline - maximumLift, color: sung)
                continue
            }
            let index = glyphs.lastIndex { $0.start <= time } ?? 0
            let active = glyphs[index]
            let halfFade = layout.fadeWidth / 2
            let from = active.x - (index == 0 ? halfFade : 0)
            let to = active.x + active.width + (index == glyphs.count - 1 ? halfFade : 0)
            let sweep = from + (to - from) * active.progress(time)
            for glyph in glyphs {
                let progress = glyph.progress(time)
                let arc = progress > 0 && progress < 1 ? sin(.pi * progress) : 0
                let long = glyph.end - glyph.start >= 1 && !glyph.text.text.trimmingCharacters(in: .whitespaces).isEmpty
                let boost = long ? 0.09 : style.wordScale ? 0.12 : 0
                let lift = math.glyphLift(at: time, start: glyph.start, maximum: maximumLift)
                context.saveGState()
                context.translateBy(x: glyph.x + glyph.width / 2, y: glyph.baseline + lift)
                let scale = 1 + boost * arc
                context.scaleBy(x: scale, y: scale)
                let glyphX = -glyph.width / 2
                if long && glyph.end - glyph.start >= 1.2 && arc > 0 {
                    context.setShadow(offset: .zero, blur: 8, color: alpha(sung, arc * 0.55).cgColor)
                }
                if time >= rowEnd {
                    glyph.text.draw(in: context, x: glyphX, baseline: 0, color: sung)
                } else {
                    let localSweep = sweep - glyph.x - glyph.width / 2
                    glyph.text.gradient(
                        in: context, x: glyphX, baseline: 0, start: localSweep - halfFade, end: localSweep + halfFade,
                        colors: [sung, base])
                }
                context.restoreGState()
            }
        }
    }

    private func drawTypewriter(
        _ context: CGContext, _ layout: LyricCanvasEffectLayout, _ time: Double, _ elapsed: Double, _ timed: Bool,
        _ p: PlayerLyricStyleParameters
    ) {
        let glyphs = layout.glyphs
        let count = glyphs.count
        guard count > 0, let first = glyphs.first, let last = glyphs.last else { return }
        let reveal = max(0.1, p.duration)
        let timeline = timed ? time : elapsed
        let finish = timed ? last.end + 0.14 : reveal + 0.32
        let latest =
            glyphs.indices.last { timeline >= (timed ? glyphs[$0].start : Double($0) * reveal / Double(count)) } ?? -1
        if latest >= 0 {
            for i in 0...latest {
                let g = glyphs[i]
                let start = timed ? g.start : Double(i) * reveal / Double(count)
                let next =
                    i + 1 < count ? (timed ? glyphs[i + 1].start : Double(i + 1) * reveal / Double(count)) : finish
                let pop = math.easeOutCubic((timeline - start) / 0.14)
                let active = math.highlight(
                    at: timeline, start: start, end: max(start + 0.001, next), attack: 0.06, release: 0.14)
                transformed(context, g, font: layout.fontSize, offsetY: (1 - pop) * 4.5, scale: 0.88 + 0.12 * pop) {
                    layers(
                        context, glyph: g, base: alpha(color(p.sung), pop), sung: alpha(color(p.sung), pop),
                        active: alpha(color(p.accent), pop), progress: 1, weight: active, glow: color(p.accent),
                        radius: 10)
                }
            }
        }
        let fade = 1 - math.smooth((timeline - finish) / 0.14)
        if p.cursor && fade > 0.01 {
            let g = latest >= 0 ? glyphs[latest] : first
            let x = latest >= 0 ? g.x + g.width + 3 : g.x
            let height = max(12, layout.fontSize * 0.86)
            let blink = 0.25 + 0.75 * (0.5 + 0.5 * cos(elapsed / 0.75 * 2 * .pi))
            let tint = alpha(color(p.accent), fade * blink)
            context.saveGState()
            context.setFillColor(tint.cgColor)
            context.setShadow(offset: .zero, blur: 8, color: tint.cgColor)
            context.addPath(
                UIBezierPath(
                    roundedRect: CGRect(x: x, y: g.baseline - height * 0.84, width: 2.2, height: height),
                    cornerRadius: 1.1
                ).cgPath)
            context.fillPath()
            context.restoreGState()
        }
    }

    private func drawInk(
        _ context: CGContext, _ layout: LyricCanvasEffectLayout, _ time: Double, _ elapsed: Double, _ timed: Bool,
        _ p: PlayerLyricStyleParameters
    ) {
        let feather = max(4, p.feather)
        let total = layout.totalWidth
        var scan = -feather
        var activeIndex: Int?
        var progress = 0.0
        var started = false
        var stopped = false
        if timed {
            for (i, run) in layout.runs.enumerated() {
                let t = run.progress(time)
                if t <= 0 {
                    stopped = true
                    break
                }
                started = true
                scan = run.logicalX + run.width * t
                if t < 1 {
                    activeIndex = i
                    progress = t
                    stopped = true
                    break
                }
            }
            if started && !stopped { scan = total + feather }
        } else {
            scan = -feather + (total + 2 * feather) * math.clamp(elapsed / max(0.15, p.duration))
        }
        let colors = [color(p.sung), color(p.accent), color(p.unlit)]
        for (i, run) in layout.runs.enumerated() {
            let local = run.x + scan - run.logicalX
            let lift = i == activeIndex ? -p.lift * sin(.pi * progress) : 0
            run.text.gradient(
                in: context, x: run.x, baseline: run.baseline + lift, start: local - feather, end: local + feather,
                colors: colors, stops: [0, 0.52, 1])
        }
    }

    private func drawBounce(
        _ context: CGContext, _ layout: LyricCanvasEffectLayout, _ time: Double, _ elapsed: Double, _ timed: Bool,
        _ p: PlayerLyricStyleParameters
    ) {
        for (i, g) in layout.glyphs.enumerated() {
            var lift = 0.0
            var scale = 1.0
            var sung = 1.0
            var active = 0.0
            if timed {
                let progress = g.progress(time)
                sung = math.smooth(progress)
                if progress > 0 && progress < 1 {
                    let arc = sin(.pi * progress)
                    lift = -p.lift * arc
                    scale = 1 + (p.scale - 1) * arc
                    active = arc * arc
                }
            } else {
                let t = elapsed - Double(i) * 0.032
                if t > 0 && t < 0.42 {
                    let arc = sin(.pi * t / 0.42)
                    lift = -p.lift * 0.85 * arc
                    scale = 1 + (p.scale - 1) * 0.65 * arc
                    active = arc * arc
                }
            }
            transformed(context, g, font: layout.fontSize, offsetY: lift, scale: scale) {
                layers(
                    context, glyph: g, base: color(p.unlit), sung: color(p.sung), active: color(p.accent),
                    progress: sung, weight: active, glow: color(p.accent), radius: 11)
            }
        }
    }

    private func drawSpotlight(
        _ context: CGContext, _ layout: LyricCanvasEffectLayout, _ time: Double, _ elapsed: Double, _ timed: Bool,
        _ p: PlayerLyricStyleParameters
    ) {
        let clarity = math.smooth(elapsed / 0.34)
        let blur = (1 - clarity) * 0.9
        if p.blur > 0.5 && blur > 0.02 {
            context.saveGState()
            context.setShadow(offset: .zero, blur: p.blur, color: alpha(color(p.unlit), blur).cgColor)
            for run in layout.runs {
                run.text.draw(in: context, x: run.x, baseline: run.baseline, color: alpha(color(p.unlit), blur * 0.6))
            }
            context.restoreGState()
        }
        guard clarity > 0.02 else { return }
        let maximum = layout.rows.map { $0.row.text.width }.max() ?? 0
        let spread = maximum > layout.totalWidth * 0.85 && layout.rows.count > 1 ? 0 : (1 - clarity) * 5
        for row in layout.rows {
            let middle = Double(row.glyphs.count - 1) / 2
            let step = min(spread, 36 / Double(max(1, row.glyphs.count - 1)))
            for (i, g) in row.glyphs.enumerated() {
                let weight =
                    timed
                    ? math.highlight(at: time, start: g.start, end: g.end)
                    : math.highlight(at: elapsed, start: 0.12, end: 0.72, attack: 0.12, release: 0.18)
                let sung = timed ? math.smooth(g.progress(time)) : math.smooth((elapsed - 0.12) / 0.22)
                let opacity = clarity * (1 - sung * (1 - weight) * 0.1)
                transformed(
                    context, g, font: layout.fontSize, offsetX: (Double(i) - middle) * step,
                    scale: 1 + (p.scale - 1) * weight
                ) {
                    layers(
                        context, glyph: g, base: alpha(color(p.unlit), opacity), sung: alpha(color(p.sung), opacity),
                        active: alpha(color(p.accent), opacity), progress: sung, weight: weight, glow: color(p.glow),
                        radius: 14)
                }
            }
        }
    }

    private func drawNeon(
        _ context: CGContext, _ layout: LyricCanvasEffectLayout, _ time: Double, _ elapsed: Double, _ timed: Bool,
        _ p: PlayerLyricStyleParameters
    ) {
        let total = layout.totalWidth
        let reveal = max(0.12, p.duration)
        let lineProgress = math.clamp(elapsed / reveal)
        var scan = total * lineProgress
        if timed {
            scan = 0
            for run in layout.runs {
                let progress = run.progress(time)
                if progress <= 0 { break }
                scan = run.logicalX + run.width * progress
                if progress < 1 { break }
            }
        }
        let shift = timed ? elapsed * 60 * p.flowSpeed : lineProgress >= 1 ? (elapsed - reveal) * 120 * p.flowSpeed : 0
        let cycle = max(160, total)
        let mod = (shift.truncatingRemainder(dividingBy: cycle) + cycle).truncatingRemainder(dividingBy: cycle)
        let c1 = color(p.sung)
        let c2 = color(p.accent)
        let c3 = color(p.glow)
        for run in layout.runs {
            run.text.draw(in: context, x: run.x, baseline: run.baseline, color: color(p.unlit))
            let width = min(run.width, scan - run.logicalX)
            guard width > 0.5 else { continue }
            let origin = run.x - run.logicalX
            context.saveGState()
            context.clip(
                to: CGRect(
                    x: run.x - 10, y: run.baseline - layout.fontSize * 1.6, width: width + 10,
                    height: layout.fontSize * 2.4))
            context.setShadow(offset: .zero, blur: 9, color: alpha(c2, 0.58).cgColor)
            run.text.gradient(
                in: context, x: run.x, baseline: run.baseline, start: origin - mod, end: origin - mod + cycle * 2,
                colors: [c1, c2, c3, c1, c2, c3, c1], stops: [0, 0.166, 0.333, 0.5, 0.666, 0.833, 1])
            context.setShadow(offset: .zero, blur: 0, color: nil)
            if scan < total - 2 && scan >= run.logicalX && scan <= run.logicalX + run.width {
                let tip = origin + scan
                run.text.gradient(
                    in: context, x: run.x, baseline: run.baseline, start: tip - 16, end: tip + 2,
                    colors: [.white.withAlphaComponent(0), .white.withAlphaComponent(235.0 / 255)])
            }
            context.restoreGState()
        }
    }

    private func waveState(_ glyphs: [LyricCanvasGlyph], time: Double, elapsed: Double, timed: Bool) -> (Double, Double)
    {
        let n = Double(glyphs.count)
        guard let first = glyphs.first, let last = glyphs.last else { return (-3, -3) }
        if !timed {
            let sweep = max(1.1, n * 0.125)
            let phase = elapsed.truncatingRemainder(dividingBy: sweep + 0.52)
            return (
                phase <= sweep ? -2 + (n + 3.5) * phase / sweep : n + 2,
                elapsed >= sweep ? n + 2 : -2 + (n + 3.5) * elapsed / sweep
            )
        }
        if time < first.start {
            let lead = math.clamp(first.start - (time - elapsed), 0.08, 0.26)
            return (time >= first.start - lead ? -2 + 1.5 * (time - first.start + lead) / lead : -3, n + 2)
        }
        if time >= last.end { return (n - 0.5 + 2 * math.clamp((time - last.end) / 0.28), n + 2) }
        for (i, g) in glyphs.enumerated() {
            if time < g.start { return (Double(i) - 0.5, n + 2) }
            if time < g.end { return (Double(i) + g.progress(time) - 0.5, n + 2) }
        }
        return (-3, n + 2)
    }

    private func drawOcean(
        _ context: CGContext, _ layout: LyricCanvasEffectLayout, _ time: Double, _ elapsed: Double, _ timed: Bool,
        _ p: PlayerLyricStyleParameters, padding: CGFloat
    ) {
        let (wave, lit) = waveState(layout.glyphs, time: time, elapsed: elapsed, timed: timed)
        if p.waveLine {
            for row in layout.rows {
                ribbon(context, row: row, wave: wave, elapsed: elapsed, font: layout.fontSize, p: p, padding: padding)
            }
        }
        for (i, g) in layout.glyphs.enumerated() {
            let distance = Double(i) - wave
            let h = math.wave(distance)
            let sway = p.sway && abs(distance) < 2 ? sin(.pi * distance / 2) : 0
            let sung = timed ? min(1, g.progress(time) * 1.35) : math.clamp(lit - Double(i) + 0.65)
            transformed(
                context, g, font: layout.fontSize, offsetX: sway * 1.5, offsetY: -p.lift * h, scale: 1 + 0.11 * h,
                rotation: sway * 4.9 * .pi / 180
            ) {
                layers(
                    context, glyph: g, base: color(p.unlit), sung: color(p.sung), active: color(p.accent),
                    progress: sung, weight: h * 0.85, glow: color(p.glow), radius: 6 + 9 * h)
            }
        }
    }

    private func ribbon(
        _ context: CGContext, row: LyricCanvasGlyphRow, wave: Double, elapsed: Double, font: CGFloat,
        p: PlayerLyricStyleParameters, padding: CGFloat
    ) {
        let glyphs = row.glyphs
        let count = glyphs.count
        guard let first = glyphs.first, let last = glyphs.last else { return }
        let local = wave - Double(row.offset)
        let active = local > -2 && local < Double(count) + 1.5
        let crest: CGFloat
        if local <= 0 {
            crest = first.x + first.width / 2 + local * max(14, first.width)
        } else if local >= Double(count - 1) {
            crest = last.x + last.width / 2 + (local - Double(count - 1)) * max(14, last.width)
        } else {
            let lo = Int(floor(local))
            let f = local - Double(lo)
            let a = glyphs[lo]
            let b = glyphs[lo + 1]
            crest = (a.x + a.width / 2) * (1 - f) + (b.x + b.width / 2) * f
        }
        let left = max(padding, row.row.x - 10)
        let right = row.row.x + row.row.text.width + 10
        guard right > left + 2 else { return }
        let avg = max(14, row.row.text.width / CGFloat(count))
        let base = row.row.baseline + max(7, font * 0.24)
        let lift = min(8, p.lift * 0.58)
        let path = CGMutablePath()
        var x = left
        while true {
            let y = base - math.wave((x - crest) / avg) * lift + sin(x * 0.055 - elapsed * 5)
            if x == left { path.move(to: .init(x: x, y: y)) } else { path.addLine(to: .init(x: x, y: y)) }
            if x == right { break }
            x = min(right, x + 3.5)
        }
        let glow = color(p.glow)
        let tip = color(p.accent)
        context.saveGState()
        context.setLineCap(.round)
        context.setLineWidth(math.clamp(font * 0.055, 1.5, 2.6))
        context.addPath(path)
        context.replacePathWithStrokedPath()
        context.clip()
        let ratio = math.clamp((crest - left) / (right - left), 0.08, 0.92)
        let colors =
            active
            ? [alpha(glow, 0), alpha(glow, 0.28), alpha(tip, 0.92), alpha(glow, 0.28), alpha(glow, 0)]
            : [alpha(glow, 0), alpha(glow, 0.24), alpha(glow, 0)]
        let stops: [CGFloat] = active ? [0, max(0, ratio - 0.22), ratio, min(1, ratio + 0.22), 1] : [0, 0.5, 1]
        if let gradient = CGGradient(
            colorsSpace: CGColorSpaceCreateDeviceRGB(), colors: colors.map(\.cgColor) as CFArray, locations: stops)
        {
            context.drawLinearGradient(gradient, start: .init(x: left, y: 0), end: .init(x: right, y: 0), options: [])
        }
        context.restoreGState()
        if active {
            for s in 0..<5 {
                let life = (elapsed * 1.8 + Double(s) * 0.21).truncatingRemainder(dividingBy: 1)
                let spread = Double(s - 2) * 9 + sin(elapsed * 6 + Double(s) * 2.1) * 3.5
                let y = row.row.baseline - font * 0.35 - p.lift * 0.85 - life * 12 + Double(abs(s - 2)) * 2
                let a = sin(life * .pi) * 0.72
                if a > 0.03 {
                    let radius = max(1, 1.4 * (1 - life * 0.35))
                    context.setFillColor(alpha(tip, a).cgColor)
                    context.fillEllipse(
                        in: CGRect(x: crest + spread - radius, y: y - radius, width: radius * 2, height: radius * 2))
                }
            }
        }
    }

    private func transformed(
        _ context: CGContext, _ glyph: LyricCanvasGlyph, font: CGFloat,
        offsetX: Double = 0, offsetY: Double = 0, scale: Double = 1, rotation: Double = 0, draw: () -> Void
    ) {
        context.saveGState()
        context.translateBy(x: glyph.x + glyph.width / 2 + offsetX, y: glyph.baseline - font * 0.35 + offsetY)
        if rotation != 0 { context.rotate(by: rotation) }
        context.scaleBy(x: scale, y: scale)
        context.translateBy(x: 0, y: font * 0.35)
        draw()
        context.restoreGState()
    }

    private func layers(
        _ context: CGContext, glyph: LyricCanvasGlyph, base: UIColor, sung: UIColor, active: UIColor,
        progress: Double, weight: Double, glow: UIColor, radius: Double
    ) {
        let s = math.clamp(progress)
        let a = math.clamp(weight)
        let x = -glyph.width / 2
        let wBase = (1 - s) * (1 - a)
        let wSung = s * (1 - a)
        if wBase > 0.01 { glyph.text.draw(in: context, x: x, baseline: 0, color: alpha(base, wBase)) }
        if wSung > 0.01 { glyph.text.draw(in: context, x: x, baseline: 0, color: alpha(sung, wSung)) }
        if a > 0.01 {
            context.saveGState()
            if radius > 0.5 { context.setShadow(offset: .zero, blur: radius, color: alpha(glow, a).cgColor) }
            glyph.text.draw(in: context, x: x, baseline: 0, color: alpha(active, a))
            context.restoreGState()
        }
    }

    /// 副行按主歌词字数加权进度独立渲染，遵循 Android SecondaryLyricCanvasDrawer。
    func secondary(
        context: CGContext, rows: [LyricCanvasWrappedRow], effect: LyricCanvasEffectLayout,
        line: LyricLine, end: Double, time: Double, style: PlayerLyricCanvasStyle
    ) {
        guard !rows.isEmpty else { return }
        if style.style == .standard || style.style == .accompanist || style.reduceMotion {
            for row in rows {
                row.text.draw(in: context, x: row.x, baseline: row.baseline, color: alpha(style.highlightColor, 0.88))
            }
            return
        }
        let p = style.parameters
        let words = line.words ?? []
        let wordMode = style.wordTiming && !words.isEmpty
        let elapsed = max(0, time - line.time)
        let progress: Double
        if wordMode && words.count > 1 {
            let total = words.reduce(0.0) { $0 + Double(max(1, $1.text.utf16.count)) }
            progress =
                words.reduce(0.0) {
                    $0 + Double(max(1, $1.text.utf16.count)) * math.clamp((time - $1.start) / max(0.001, $1.duration))
                } / max(1, total)
        } else {
            progress = math.clamp((time - line.time) / max(0.001, end - line.time))
        }

        let glyphs = effect.secondaryGlyphs
        let count = Double(glyphs.count)
        let size = effect.secondaryFontSize
        guard count > 0 else { return }
        let position = progress * count
        switch style.style {
        case .typewriter:
            let reveal = max(0.1, p.duration)
            let effective = wordMode ? progress : math.clamp(elapsed / reveal)
            let cursor = effective * count
            let last = min(glyphs.count - 1, max(0, Int(floor(cursor))))
            for i in 0...last {
                let glyph = glyphs[i]
                let pop = math.easeOutCubic(cursor - Double(i))
                let active = i == last ? math.clamp(1 - pop * 0.5) : 0
                transformed(context, glyph, font: size, offsetY: (1 - pop) * 3, scale: 0.9 + 0.1 * pop) {
                    layers(
                        context, glyph: glyph, base: alpha(color(p.sung), pop), sung: alpha(color(p.sung), pop),
                        active: alpha(color(p.accent), pop), progress: 1, weight: active, glow: color(p.accent),
                        radius: 7)
                }
            }
            let fade = effective >= 1 ? 1 - math.smooth((elapsed - reveal) / 0.16) : 1
            if p.cursor && fade > 0.01 {
                let glyph = glyphs[last]
                let height = max(10, size * 0.84)
                let blink = 0.25 + 0.75 * (0.5 + 0.5 * cos(elapsed / 0.75 * 2 * .pi))
                let tint = alpha(color(p.accent), fade * blink)
                context.saveGState()
                context.setFillColor(tint.cgColor)
                context.setShadow(offset: .zero, blur: 6, color: tint.cgColor)
                context.addPath(
                    UIBezierPath(
                        roundedRect: CGRect(
                            x: glyph.x + glyph.width + 2.5, y: glyph.baseline - height * 0.84, width: 1.8,
                            height: height), cornerRadius: 0.9
                    ).cgPath)
                context.fillPath()
                context.restoreGState()
            }
        case .ink:
            let feather = max(4, p.feather * 0.85)
            let total = rows.reduce(0.0) { $0 + $1.text.width }
            let fraction = wordMode ? progress : math.clamp(elapsed / max(0.15, p.duration))
            let scan = -feather + (total + 2 * feather) * fraction
            var consumed: CGFloat = 0
            for row in rows {
                let local = scan - consumed
                let lift =
                    local > 0 && local < row.text.width ? -p.lift * 0.65 * sin(.pi * local / max(1, row.text.width)) : 0
                row.text.gradient(
                    in: context, x: row.x, baseline: row.baseline + lift, start: row.x + local - feather,
                    end: row.x + local + feather, colors: [color(p.sung), color(p.accent), color(p.unlit)],
                    stops: [0, 0.52, 1])
                consumed += row.text.width
            }
        case .bounce:
            for (i, glyph) in glyphs.enumerated() {
                var lift = 0.0
                var scale = 1.0
                var sung = 1.0
                var active = 0.0
                if wordMode {
                    let local = math.clamp(position - Double(i))
                    sung = math.smooth(local)
                    if local > 0 && local < 1 {
                        let arc = sin(.pi * local)
                        lift = -p.lift * 0.55 * arc
                        scale = 1 + (p.scale - 1) * 0.55 * arc
                        active = arc * arc
                    }
                } else {
                    let local = elapsed - Double(i) * 0.028
                    if local > 0 && local < 0.4 {
                        let arc = sin(.pi * local / 0.4)
                        lift = -p.lift * 0.55 * 0.8 * arc
                        scale = 1 + (p.scale - 1) * 0.45 * arc
                        active = arc * arc
                    }
                }
                transformed(context, glyph, font: size, offsetY: lift, scale: scale) {
                    layers(
                        context, glyph: glyph, base: color(p.unlit), sung: color(p.sung), active: color(p.accent),
                        progress: sung, weight: active, glow: color(p.accent), radius: 8)
                }
            }
        case .spotlight:
            let focus = math.smooth(elapsed / 0.34)
            guard focus > 0.02 else { return }
            for (i, glyph) in glyphs.enumerated() {
                let sung = math.smooth(position - Double(i))
                let distance = abs(Double(i) + 0.5 - position)
                let active = distance < 1.5 ? 0.5 * (1 + cos(.pi * distance / 1.5)) : 0
                let opacity = focus * (1 - sung * (1 - active) * 0.08)
                transformed(context, glyph, font: size, scale: 1 + (p.scale - 1) * 0.55 * active) {
                    layers(
                        context, glyph: glyph, base: alpha(color(p.unlit), opacity),
                        sung: alpha(color(p.sung), opacity),
                        active: alpha(color(p.accent), opacity), progress: sung, weight: active, glow: color(p.glow),
                        radius: 10)
                }
            }
        case .neon:
            let lineP = math.clamp(elapsed / max(0.12, p.duration))
            let effective = wordMode ? progress : lineP
            let total = rows.reduce(0.0) { $0 + $1.text.width }
            let fade = max(1, LyricCanvasText("M", font: UIFont.systemFont(ofSize: size, weight: .bold)).width)
            let scan = -fade / 2 + (total + fade) * effective
            let cycle = max(140, total)
            let shift = wordMode || lineP >= 1 ? elapsed * 70 * p.flowSpeed : 0
            let mod = (shift.truncatingRemainder(dividingBy: cycle) + cycle).truncatingRemainder(dividingBy: cycle)
            let c1 = color(p.sung)
            let c2 = color(p.accent)
            let c3 = color(p.glow)
            var consumed: CGFloat = 0
            for row in rows {
                row.text.draw(in: context, x: row.x, baseline: row.baseline, color: color(p.unlit))
                let local = scan - consumed
                if effective > 0.005 && local > -fade / 2 {
                    let origin = row.x - consumed
                    let pad = max(fade / 2, size * 0.5)
                    let bounds = CGRect(
                        x: row.x - pad, y: row.baseline - size * 1.6, width: row.text.width + 2 * pad,
                        height: size * 2.4)
                    context.saveGState()
                    context.clip(to: bounds)
                    context.beginTransparencyLayer(auxiliaryInfo: nil)
                    context.setShadow(offset: .zero, blur: 7, color: alpha(c2, 0.52).cgColor)
                    row.text.gradient(
                        in: context, x: row.x, baseline: row.baseline, start: origin - mod,
                        end: origin - mod + cycle * 2,
                        colors: [c1, c2, c3, c1, c2, c3, c1], stops: [0, 0.166, 0.333, 0.5, 0.666, 0.833, 1])
                    context.setShadow(offset: .zero, blur: 0, color: nil)
                    if effective < 0.995 && local >= 0 && local <= row.text.width {
                        row.text.gradient(
                            in: context, x: row.x, baseline: row.baseline, start: row.x + local - 13,
                            end: row.x + local + 2, colors: [.clear, .white.withAlphaComponent(235.0 / 255)])
                    }
                    if local < row.text.width + fade / 2,
                        let gradient = CGGradient(
                            colorsSpace: CGColorSpaceCreateDeviceRGB(),
                            colors: [UIColor.white.cgColor, UIColor.white.withAlphaComponent(0).cgColor] as CFArray,
                            locations: [0, 1])
                    {
                        context.setBlendMode(.destinationIn)
                        context.drawLinearGradient(
                            gradient, start: CGPoint(x: row.x + local - fade / 2, y: 0),
                            end: CGPoint(x: row.x + local + fade / 2, y: 0),
                            options: [.drawsBeforeStartLocation, .drawsAfterEndLocation])
                    }
                    context.endTransparencyLayer()
                    context.restoreGState()
                }
                consumed += row.text.width
            }
        case .ocean:
            let sweep = max(0.95, count * 0.095)
            let phase = elapsed.truncatingRemainder(dividingBy: sweep + 0.48)
            let wave =
                wordMode
                ? -1.5 + (count + 2.5) * progress : phase <= sweep ? -1.8 + (count + 3.2) * phase / sweep : count + 2
            let lit = wordMode ? position : elapsed >= sweep ? count + 2 : -1.8 + (count + 3.2) * elapsed / sweep
            for (i, glyph) in glyphs.enumerated() {
                let d = Double(i) - wave
                let h = math.wave(d)
                let tilt = p.sway && abs(d) < 2 ? sin(.pi * d / 2) * 4.9 * 0.65 * .pi / 180 : 0
                transformed(
                    context, glyph, font: size, offsetY: -p.lift * 0.52 * h, scale: 1 + 0.08 * h, rotation: tilt
                ) {
                    layers(
                        context, glyph: glyph, base: color(p.unlit), sung: color(p.sung), active: color(p.accent),
                        progress: math.clamp(lit - Double(i) + 0.65), weight: h * 0.8, glow: color(p.glow),
                        radius: 4 + 6 * h)
                }
            }
        case .standard, .accompanist: break
        }
    }
}

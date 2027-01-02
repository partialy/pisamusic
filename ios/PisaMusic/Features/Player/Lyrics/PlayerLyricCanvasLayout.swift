import CoreText
import UIKit

nonisolated enum PlayerLyricSecondaryMode: Equatable, Sendable {
    case off, translation, romanization

    func text(in line: LyricLine) -> String? {
        switch self {
        case .off: nil
        case .translation: line.translation
        case .romanization: line.romanization
        }
    }
}

struct PlayerLyricCanvasStyle: Equatable {
    var style: PlayerLyricStyle
    var parameters: PlayerLyricStyleParameters
    var fontSize: CGFloat
    var alignment: PlayerLyricAlignment
    var inactiveOpacity: Double
    var inactiveBlur: Bool
    var blurStrength: Double
    var wordTiming: Bool
    var wordScale: Bool
    var framesPerSecond: Int
    var secondary: PlayerLyricSecondaryMode
    var reduceMotion: Bool
    var untimed = false

    var accompanist: Bool { style == .accompanist }
    var normalSize: CGFloat { accompanist ? parameters.accompanistFontSize : fontSize }
    var activeSize: CGFloat { accompanist ? parameters.accompanistFontSize : normalSize + 4 }
    var horizontalPadding: CGFloat { accompanist ? 44 : 26 }
    var fontWeight: UIFont.Weight { accompanist && !parameters.bold ? .regular : .bold }
    var rowGap: CGFloat { max(28, normalSize * 0.92) * 1.28 }
    var wrappedGap: CGFloat { max(8, normalSize * 0.22) }
    var anchor: CGFloat { accompanist ? parameters.accompanistPosition.fraction : 0.5 }

    var normalColor: UIColor {
        let color = accompanist ? LyricCanvasColor.color(parameters.sung) : UIColor(white: 215 / 255, alpha: 1)
        return color.withAlphaComponent(accompanist ? 0.4 : inactiveOpacity)
    }

    var highlightColor: UIColor {
        switch style {
        case .standard: .white
        case .accompanist, .typewriter, .ink, .bounce, .spotlight, .neon, .ocean:
            LyricCanvasColor.color(parameters.sung)
        }
    }

    var activeExtraHeight: CGFloat {
        switch style {
        case .spotlight: max(0, activeSize * (parameters.scale - 1)) + parameters.blur * 1.5
        default: 0
        }
    }

    func hasSameLayout(as other: Self) -> Bool {
        normalSize == other.normalSize && activeSize == other.activeSize && fontWeight == other.fontWeight
            && alignment == other.alignment && horizontalPadding == other.horizontalPadding && secondary == other.secondary
    }
}

enum LyricCanvasColor {
    static func color(_ argb: Int) -> UIColor {
        UIColor(
            red: CGFloat((argb >> 16) & 255) / 255, green: CGFloat((argb >> 8) & 255) / 255,
            blue: CGFloat(argb & 255) / 255, alpha: CGFloat((argb >> 24) & 255) / 255)
    }

    static func alpha(_ color: UIColor, _ opacity: Double) -> UIColor {
        color.withAlphaComponent(color.cgColor.alpha * PlayerLyricMotionMath.clamp(opacity))
    }

    static func blend(_ from: UIColor, _ to: UIColor, _ fraction: Double) -> UIColor {
        let t = CGFloat(PlayerLyricMotionMath.clamp(fraction))
        var r: CGFloat = 0
        var g: CGFloat = 0
        var b: CGFloat = 0
        var a: CGFloat = 0
        var rr: CGFloat = 0
        var gg: CGFloat = 0
        var bb: CGFloat = 0
        var aa: CGFloat = 0
        from.getRed(&r, green: &g, blue: &b, alpha: &a)
        to.getRed(&rr, green: &gg, blue: &bb, alpha: &aa)
        return UIColor(red: r + (rr - r) * t, green: g + (gg - g) * t, blue: b + (bb - b) * t, alpha: a + (aa - a) * t)
    }
}

private enum LyricCanvasGradients {
    private struct Key: Hashable {
        let colors: [Int]
        let stops: [CGFloat]?
    }
    private static var cache: [Key: CGGradient] = [:]

    static func gradient(colors: [UIColor], stops: [CGFloat]?) -> CGGradient? {
        guard colors.count >= 2 else { return nil }
        let key = Key(
            colors: colors.map { color in
                var r: CGFloat = 0
                var g: CGFloat = 0
                var b: CGFloat = 0
                var a: CGFloat = 0
                color.getRed(&r, green: &g, blue: &b, alpha: &a)
                return Int(a * 255) << 24 | Int(r * 255) << 16 | Int(g * 255) << 8 | Int(b * 255)
            }, stops: stops)
        if let gradient = cache[key] { return gradient }
        guard
            let gradient = CGGradient(
                colorsSpace: CGColorSpaceCreateDeviceRGB(), colors: colors.map(\.cgColor) as CFArray, locations: stops)
        else { return nil }
        if cache.count >= 64 { cache.removeAll(keepingCapacity: true) }
        cache[key] = gradient
        return gradient
    }
}

struct LyricCanvasText {
    let line: CTLine
    let text: String
    let width: CGFloat

    init(_ text: String, font: UIFont) {
        self.text = text
        let attributed = NSAttributedString(
            string: text,
            attributes: [
                .font: font,
                NSAttributedString.Key(kCTForegroundColorFromContextAttributeName as String): true,
            ])
        line = CTLineCreateWithAttributedString(attributed)
        width = max(0, CGFloat(CTLineGetTypographicBounds(line, nil, nil, nil)))
    }

    func draw(in context: CGContext, x: CGFloat, baseline: CGFloat, color: UIColor) {
        context.saveGState()
        context.translateBy(x: x, y: baseline)
        context.scaleBy(x: 1, y: -1)
        context.setFillColor(color.cgColor)
        context.textMatrix = .identity
        context.textPosition = .zero
        context.setTextDrawingMode(.fill)
        CTLineDraw(line, context)
        context.restoreGState()
    }

    func gradient(
        in context: CGContext, x: CGFloat, baseline: CGFloat, start: CGFloat, end: CGFloat,
        colors: [UIColor], stops: [CGFloat]? = nil
    ) {
        guard let gradient = LyricCanvasGradients.gradient(colors: colors, stops: stops) else { return }
        self.gradient(in: context, x: x, baseline: baseline, start: start, end: end, gradient: gradient)
    }

    func gradient(
        in context: CGContext, x: CGFloat, baseline: CGFloat, start: CGFloat, end: CGFloat, gradient: CGGradient
    ) {
        context.saveGState()
        context.translateBy(x: x, y: baseline)
        context.scaleBy(x: 1, y: -1)
        context.textMatrix = .identity
        context.textPosition = .zero
        context.setTextDrawingMode(.clip)
        CTLineDraw(line, context)
        context.drawLinearGradient(
            gradient, start: CGPoint(x: start - x, y: 0),
            end: CGPoint(x: max(start + 0.001, end) - x, y: 0),
            options: [.drawsBeforeStartLocation, .drawsAfterEndLocation])
        context.restoreGState()
    }
}

struct LyricCanvasWrappedRow {
    var text: LyricCanvasText
    var range: NSRange
    var x: CGFloat
    var baseline: CGFloat
}

struct LyricCanvasGlyph {
    var text: LyricCanvasText
    var x: CGFloat
    var baseline: CGFloat
    var width: CGFloat
    var logicalX: CGFloat
    var start: Double
    var end: Double
    var rowIndex: Int

    func progress(_ time: Double) -> Double {
        PlayerLyricMotionMath.clamp((time - start) / max(0.001, end - start))
    }
}

struct LyricCanvasGlyphRow {
    var row: LyricCanvasWrappedRow
    var glyphs: [LyricCanvasGlyph]
    var offset: Int
}

struct LyricCanvasEffectLayout {
    var rows: [LyricCanvasGlyphRow]
    var glyphs: [LyricCanvasGlyph]
    var runs: [LyricCanvasGlyph]
    var totalWidth: CGFloat
    var fadeWidth: CGFloat
    var fontSize: CGFloat
    var secondaryGlyphs: [LyricCanvasGlyph]
    var secondaryFontSize: CGFloat
}

struct LyricCanvasBlock {
    var main: [LyricCanvasWrappedRow]
    var secondary: [LyricCanvasWrappedRow]
    var height: CGFloat
    var font: UIFont
}

/// 折行始终按激活字号计算，普通行与当前行共享断行位置，与 Android RowDualLayout 一致。
final class PlayerLyricCanvasLayout {
    private struct Pair {
        var normal: LyricCanvasBlock
        var active: LyricCanvasBlock
    }

    let lyrics: [LyricLine]
    let style: PlayerLyricCanvasStyle
    let width: CGFloat
    let typography: PlayerLyricTypography
    private var pairs: [Int: Pair] = [:]
    private var pairOrder: [Int] = []
    private var heights: [Int: (normal: CGFloat, active: CGFloat)] = [:]
    private var effects: [Int: LyricCanvasEffectLayout] = [:]
    private var effectOrder: [Int] = []

    init(lyrics: [LyricLine], style: PlayerLyricCanvasStyle, width: CGFloat) {
        self.lyrics = lyrics
        self.style = style
        self.width = width
        typography = .init(
            normal: .systemFont(ofSize: style.normalSize, weight: style.fontWeight),
            active: .systemFont(ofSize: style.activeSize, weight: style.fontWeight),
            weight: style.fontWeight, secondary: style.secondary, wrappedGap: style.wrappedGap,
            textWidth: max(1, width - 2 * style.horizontalPadding))
    }

    var pivotX: CGFloat {
        switch style.alignment {
        case .leading: style.horizontalPadding
        case .center: width / 2
        case .trailing: width - style.horizontalPadding
        }
    }

    func font(_ size: CGFloat) -> UIFont {
        .systemFont(ofSize: size, weight: style.fontWeight)
    }

    func endTime(_ index: Int) -> Double {
        let line = lyrics[index]
        let next = lyrics.indices.contains(index + 1) ? lyrics[index + 1].time : (line.endTime ?? line.time + 5)
        return max(line.time + 0.4, next, line.endTime ?? line.words?.map { $0.start + $0.duration }.max() ?? line.time)
    }

    func block(_ index: Int, active: Bool) -> LyricCanvasBlock {
        if let pair = pairs[index] { return active ? pair.active : pair.normal }
        let line = lyrics[index]
        let rows = typography.rows(for: line)
        let pair = Pair(
            normal: makeBlock(rows, active: false), active: makeBlock(rows, active: true))
        pairs[index] = pair
        heights[index] = (pair.normal.height, pair.active.height)
        pairOrder.append(index)
        if pairOrder.count > 256 { pairs.removeValue(forKey: pairOrder.removeFirst()) }
        return active ? pair.active : pair.normal
    }

    func height(_ index: Int, active: Bool) -> CGFloat {
        if let height = heights[index] { return active ? height.active : height.normal }
        return block(index, active: active).height
    }

    func cachedHeight(_ index: Int, active: Bool) -> CGFloat? {
        guard let height = heights[index] else { return nil }
        return active ? height.active : height.normal
    }

    func effect(_ index: Int) -> LyricCanvasEffectLayout {
        if let cached = effects[index] { return cached }
        let line = lyrics[index]
        let block = block(index, active: true)
        let source = line.text as NSString
        let lineEnd = endTime(index)
        var timings = Array(repeating: (line.time, lineEnd), count: max(1, source.length))
        var wordRanges: [(NSRange, Double, Double)] = []
        if let words = line.words, words.map(\.text).joined() == line.text, !words.isEmpty {
            var offset = 0
            for word in words {
                let syllables = Array(word.text)
                let duration = max(0.001, word.duration)
                let wordLength = word.text.utf16.count
                wordRanges.append((NSRange(location: offset, length: wordLength), word.start, word.start + duration))
                for (i, syllable) in syllables.enumerated() {
                    let start = word.start + duration * Double(i) / Double(syllables.count)
                    let end = word.start + duration * Double(i + 1) / Double(syllables.count)
                    for _ in 0..<String(syllable).utf16.count {
                        if timings.indices.contains(offset) { timings[offset] = (start, max(start + 0.001, end)) }
                        offset += 1
                    }
                }
            }
        } else {
            for i in 0..<source.length {
                timings[i] = (
                    line.time + (lineEnd - line.time) * Double(i) / Double(max(1, source.length)),
                    line.time + (lineEnd - line.time) * Double(i + 1) / Double(max(1, source.length))
                )
            }
        }
        var rows: [LyricCanvasGlyphRow] = []
        var glyphs: [LyricCanvasGlyph] = []
        var runs: [LyricCanvasGlyph] = []
        var logicalX: CGFloat = 0
        for (rowIndex, row) in block.main.enumerated() {
            let content = row.text.text
            let rowOffset = glyphs.count
            var rowGlyphs: [LyricCanvasGlyph] = []
            var offset = 0
            for grapheme in content {
                let text = String(grapheme)
                let length = text.utf16.count
                let x1 = CTLineGetOffsetForStringIndex(row.text.line, offset, nil)
                let x2 = CTLineGetOffsetForStringIndex(row.text.line, offset + length, nil)
                let startIndex = min(timings.count - 1, row.range.location + offset)
                let endIndex = min(timings.count - 1, startIndex + length - 1)
                let left = min(x1, x2)
                let glyph = LyricCanvasGlyph(
                    text: .init(text, font: block.font), x: row.x + left, baseline: row.baseline,
                    width: abs(x2 - x1), logicalX: logicalX + left, start: timings[startIndex].0,
                    end: max(timings[startIndex].0 + 0.001, timings[endIndex].1), rowIndex: rowIndex)
                rowGlyphs.append(glyph)
                glyphs.append(glyph)
                offset += length
            }
            if wordRanges.isEmpty {
                runs.append(
                    .init(
                        text: row.text, x: row.x, baseline: row.baseline, width: row.text.width, logicalX: logicalX,
                        start: line.time, end: lineEnd, rowIndex: rowIndex))
            } else {
                for (range, start, end) in wordRanges {
                    let overlap = NSIntersectionRange(range, row.range)
                    guard overlap.length > 0 else { continue }
                    let relStart = overlap.location - row.range.location
                    let relEnd = relStart + overlap.length
                    let x1 = CTLineGetOffsetForStringIndex(row.text.line, relStart, nil)
                    let x2 = CTLineGetOffsetForStringIndex(row.text.line, relEnd, nil)
                    let duration = max(0.001, end - start)
                    let divisor = Double(max(1, range.length))
                    let subStart = start + duration * Double(overlap.location - range.location) / divisor
                    let subEnd = start + duration * Double(NSMaxRange(overlap) - range.location) / divisor
                    runs.append(
                        .init(
                            text: .init(source.substring(with: overlap), font: block.font), x: row.x + min(x1, x2),
                            baseline: row.baseline,
                            width: abs(x2 - x1), logicalX: logicalX + min(x1, x2), start: subStart,
                            end: max(subStart + 0.001, subEnd), rowIndex: rowIndex))
                }
            }
            rows.append(.init(row: row, glyphs: rowGlyphs, offset: rowOffset))
            logicalX += row.text.width
        }
        let subFont = font(max(11, style.activeSize - 1))
        var secondaryGlyphs: [LyricCanvasGlyph] = []
        var secondaryX: CGFloat = 0
        for (rowIndex, row) in block.secondary.enumerated() {
            var offset = 0
            for character in row.text.text {
                let text = String(character)
                let length = text.utf16.count
                let x1 = CTLineGetOffsetForStringIndex(row.text.line, offset, nil)
                let x2 = CTLineGetOffsetForStringIndex(row.text.line, offset + length, nil)
                let left = min(x1, x2)
                secondaryGlyphs.append(
                    .init(
                        text: .init(text, font: subFont), x: row.x + left, baseline: row.baseline,
                        width: abs(x2 - x1), logicalX: secondaryX + left, start: line.time, end: lineEnd,
                        rowIndex: rowIndex))
                offset += length
            }
            secondaryX += row.text.width
        }
        let result = LyricCanvasEffectLayout(
            rows: rows, glyphs: glyphs, runs: runs, totalWidth: logicalX,
            fadeWidth: max(1, LyricCanvasText("M", font: block.font).width), fontSize: block.font.pointSize,
            secondaryGlyphs: secondaryGlyphs, secondaryFontSize: subFont.pointSize)
        effects[index] = result
        effectOrder.append(index)
        if effectOrder.count > 8 { effects.removeValue(forKey: effectOrder.removeFirst()) }
        return result
    }

    private func makeBlock(_ rows: PlayerLyricTypography.Rows, active: Bool) -> LyricCanvasBlock {
        let mainFont = active ? typography.active : typography.normal
        let subFont = active ? typography.activeSecondary : typography.normalSecondary
        let metrics = typography.metrics(main: rows.main.count, secondary: rows.secondary.count, active: active)
        func drawRows(_ ranges: [NSRange], source: NSString, font: UIFont, top: CGFloat, gap: CGFloat)
            -> [LyricCanvasWrappedRow]
        {
            ranges.enumerated().map { i, range in
                let text = LyricCanvasText(source.substring(with: range), font: font)
                let x: CGFloat
                switch style.alignment {
                case .leading: x = style.horizontalPadding
                case .center: x = (width - text.width) / 2
                case .trailing: x = width - style.horizontalPadding - text.width
                }
                return .init(
                    text: text, range: range, x: x,
                    baseline: top + font.ascender + CGFloat(i) * (font.ascender - font.descender + gap))
            }
        }
        let top = -metrics.height / 2
        return .init(
            main: drawRows(rows.main, source: rows.mainText, font: mainFont, top: top, gap: metrics.mainGap),
            secondary: drawRows(
                rows.secondary, source: rows.secondaryText, font: subFont,
                top: top + metrics.secondaryOffset, gap: metrics.subGap),
            height: metrics.height, font: mainFont)
    }
}

/// 浏览预排版只测量行高，和画布共用折行及间距计算。
nonisolated struct PlayerLyricTypography: Sendable {
    struct Rows {
        let mainText: NSString
        let secondaryText: NSString
        let main: [NSRange]
        let secondary: [NSRange]
    }

    struct Metrics {
        let height: CGFloat
        let secondaryOffset: CGFloat
        let mainGap: CGFloat
        let subGap: CGFloat
    }

    let normal: UIFont
    let active: UIFont
    let normalSecondary: UIFont
    let activeSecondary: UIFont
    let secondary: PlayerLyricSecondaryMode
    let wrappedGap: CGFloat
    let textWidth: CGFloat

    init(
        normal: UIFont, active: UIFont, weight: UIFont.Weight, secondary: PlayerLyricSecondaryMode,
        wrappedGap: CGFloat, textWidth: CGFloat
    ) {
        self.normal = normal
        self.active = active
        normalSecondary = .systemFont(ofSize: max(11, normal.pointSize - 1), weight: weight)
        activeSecondary = .systemFont(ofSize: max(11, active.pointSize - 1), weight: weight)
        self.secondary = secondary
        self.wrappedGap = wrappedGap
        self.textWidth = textWidth
    }

    func measure(_ lyrics: [LyricLine]) -> [(normal: CGFloat, active: CGFloat)] {
        var heights: [(normal: CGFloat, active: CGFloat)] = []
        heights.reserveCapacity(lyrics.count)
        for lyric in lyrics {
            if Task.isCancelled { return [] }
            let rows = rows(for: lyric)
            heights.append((
                metrics(main: rows.main.count, secondary: rows.secondary.count, active: false).height,
                metrics(main: rows.main.count, secondary: rows.secondary.count, active: true).height
            ))
        }
        return heights
    }

    func rows(for line: LyricLine) -> Rows {
        let secondaryText = secondary.text(in: line) ?? ""
        return .init(
            mainText: line.text as NSString, secondaryText: secondaryText as NSString,
            main: wrap(line.text, font: active), secondary: wrap(secondaryText, font: activeSecondary))
    }

    private func wrap(_ text: String, font: UIFont) -> [NSRange] {
        guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return [] }
        let ns = text as NSString
        let typesetter = CTTypesetterCreateWithAttributedString(
            NSAttributedString(string: text, attributes: [.font: font]))
        var offset = 0
        var result: [NSRange] = []
        let boundaries = CharacterSet(charactersIn: "，。！？、；：,.!?;:)]）】》").union(.whitespacesAndNewlines)
        while offset < ns.length {
            let count = max(1, CTTypesetterSuggestClusterBreak(typesetter, offset, textWidth))
            let rawEnd = min(ns.length, offset + count)
            var end = rawEnd
            if rawEnd < ns.length {
                for i in stride(from: rawEnd, through: offset + 1, by: -1) {
                    if let scalar = UnicodeScalar(ns.character(at: i - 1)), boundaries.contains(scalar) {
                        end = i
                        break
                    }
                }
            }
            let range = ns.rangeOfComposedCharacterSequences(
                for: NSRange(location: offset, length: max(1, end - offset)))
            result.append(range)
            offset = NSMaxRange(range)
            while offset < ns.length, let scalar = UnicodeScalar(ns.character(at: offset)),
                CharacterSet.whitespacesAndNewlines.contains(scalar)
            { offset += 1 }
        }
        return result
    }

    func metrics(main: Int, secondary: Int, active selected: Bool) -> Metrics {
        let mainFont = selected ? active : normal
        let subFont = selected ? activeSecondary : normalSecondary
        let ratio = mainFont.pointSize / max(1, active.pointSize)
        let mainH = mainFont.ascender - mainFont.descender
        let mainGap = wrappedGap * ratio
        let subH = subFont.ascender - subFont.descender
        let subGap = wrappedGap * 0.65 * ratio
        let mainBlock = mainH * CGFloat(max(1, main)) + mainGap * CGFloat(max(0, main - 1))
        let subBlock = subH * CGFloat(secondary) + subGap * CGFloat(max(0, secondary - 1))
        let offset = mainBlock + (secondary > 0 ? max(8, mainFont.pointSize * 0.36) : 0)
        return .init(
            height: offset + subBlock, secondaryOffset: offset, mainGap: mainGap, subGap: subGap)
    }
}

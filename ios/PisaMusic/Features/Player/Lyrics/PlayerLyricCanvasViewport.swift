import SwiftUI
import UIKit

/// SwiftUI 播放页、设置预览共用 Android 同参数的原生歌词画布。
struct PlayerLyricCanvasViewport: UIViewRepresentable {
    let lines: [LyricLine]
    let style: PlayerLyricCanvasStyle
    var outro: PlayerLyricOutro? = nil
    let isPlaying: Bool
    var rate: Double = 1
    var renderingActive = true
    var isPureMode = false
    let position: () -> Double
    var onSeek: (Double) -> Void = { _ in }
    var onInteraction: () -> Void = {}
    var onRestore: () -> Void = {}
    var onScrollState: (Bool) -> Void = { _ in }

    func makeUIView(context: Context) -> PlayerLyricCanvasView { PlayerLyricCanvasView() }

    func updateUIView(_ view: PlayerLyricCanvasView, context: Context) {
        view.configure(
            lines: lines, style: style, outro: outro, playing: isPlaying, rate: rate, active: renderingActive,
            pure: isPureMode,
            position: position, onSeek: onSeek, onInteraction: onInteraction, onRestore: onRestore,
            onScrollState: onScrollState)
    }

    static func dismantleUIView(_ view: PlayerLyricCanvasView, coordinator: ()) { view.stopRendering() }
}

@MainActor
final class PlayerLyricCanvasView: UIView, UIGestureRecognizerDelegate {
    private enum VisualRow {
        case lyric(Int)
        case gap(PlayerLyricInterlude)
    }
    private struct HitRow {
        let index: Int
        let rect: CGRect
    }

    private var lyrics: [LyricLine] = []
    private var sourceLyrics: [LyricLine] = []
    private var outro: PlayerLyricOutro?
    private let outroRenderer = PlayerLyricOutroRenderer()
    private var style: PlayerLyricCanvasStyle?
    private var layout: PlayerLyricCanvasLayout?
    private var visual: [VisualRow] = []
    private var lyricToVisual: [Int] = []
    private var gapVisual: [(Int, PlayerLyricInterlude)] = []
    private var activeIndex = -1
    private var selectedVisual = -1
    private var focusVisual = -1
    private var activeGap: PlayerLyricInterlude?
    private let motion = PlayerLyricScrollMotion()
    private let renderer = PlayerLyricCanvasRenderer()
    private let blurCache = NSCache<NSString, UIImage>()
    private var blurLayoutID = UUID()
    private var blurTasks: [String: Task<Void, Never>] = [:]
    private var hits: [HitRow] = []
    private var drawnCenters: [Int: CGFloat] = [:]
    private var drawingTime = 0.0
    private var playing = false
    private var renderingActive = true
    private var rate = 1.0
    private var pureMode = false
    private var readPosition: () -> Double = { 0 }
    private var seek: (Double) -> Void = { _ in }
    private var interaction: () -> Void = {}
    private var restore: () -> Void = {}
    private var scrollState: (Bool) -> Void = { _ in }
    private var displayLink: CADisplayLink?
    private var clockTarget: ClockTarget?
    private var wakeTimer: Timer?
    private var lastTick = 0.0
    private var configuredFPS: Float = 0

    private var browsing = false
    private var dragging = false
    private var flinging = false
    private var returning = false
    private var returnOmega = 7.8
    private var manualScroll = 0.0
    private var rawScroll = 0.0
    private var velocity = 0.0
    private var browseCenters: [Double] = []
    private var measuredBrowseHeights: [(normal: CGFloat, active: CGFloat)]?
    private var browseMeasurementTask: Task<Void, Never>?
    private var browseSelected = -1
    private var resumeAt = 0.0
    private var blurFactor = 1.0
    private var lastPanY = 0.0
    private var accessibilityIndices: [Int] = []
    private var pressedIndex: Int?
    private var pressValue = 0.0
    private var pressStart = 0.0
    private var pressTarget = 0.0
    private var pressElapsed = 0.0
    private var pressDuration = 0.0
    private var pressAnimating: Bool { pressElapsed < pressDuration }
    private var transientMotion: Bool { dragging || flinging || returning || motion.active || pressAnimating }
    private var desiredBlur: Double { browsing && !returning ? 0 : 1 }

    private final class AccessibleLine: UIAccessibilityElement {
        var activateLine: (() -> Void)?
        override func accessibilityActivate() -> Bool {
            activateLine?()
            return true
        }
    }

    private final class ClockTarget: NSObject {
        weak var view: PlayerLyricCanvasView?
        init(_ view: PlayerLyricCanvasView) { self.view = view }
        @objc func tick(_ link: CADisplayLink) { view?.tick(link.timestamp) }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        isOpaque = false
        backgroundColor = .clear
        clipsToBounds = true
        contentMode = .redraw
        blurCache.totalCostLimit = 12 * 1024 * 1024
        let pan = UIPanGestureRecognizer(target: self, action: #selector(handlePan(_:)))
        pan.delegate = self
        pan.maximumNumberOfTouches = 1
        addGestureRecognizer(pan)
    }
    required init?(coder: NSCoder) { nil }

    func configure(
        lines: [LyricLine], style: PlayerLyricCanvasStyle, outro: PlayerLyricOutro?, playing: Bool, rate: Double,
        active: Bool, pure: Bool,
        position: @escaping () -> Double, onSeek: @escaping (Double) -> Void, onInteraction: @escaping () -> Void,
        onRestore: @escaping () -> Void, onScrollState: @escaping (Bool) -> Void
    ) {
        let linesChanged = sourceLyrics != lines || self.outro != outro
        let styleChanged = self.style != style
        let layoutChanged = self.style?.hasSameLayout(as: style) != true
        let playChanged = self.playing != playing
        let renderChanged = renderingActive != active
        if self.style?.untimed != style.untimed || self.style?.activeExtraHeight != style.activeExtraHeight {
            browseSelected = -1
        }
        readPosition = position
        seek = onSeek
        interaction = onInteraction
        restore = onRestore
        scrollState = onScrollState
        self.playing = playing
        self.rate = max(0.1, rate)
        renderingActive = active
        pureMode = pure
        self.style = style
        if linesChanged {
            self.outro = outro
            sourceLyrics = lines
            lyrics = outro.map { lines + [$0.line] } ?? lines
            buildTimeline()
            focusVisual = -1
            activeIndex = -1
            selectedVisual = -1
            browsing = false
            dragging = false
            manualScroll = 0
            rawScroll = 0
            returning = false
            flinging = false
            pressValue = 0
            pressDuration = 0
            pressedIndex = nil
            pressTarget = 0
            accessibilityIndices = []
            accessibilityElements = nil
            blurFactor = 1
        }
        if linesChanged || layoutChanged { invalidateLayout() }
        let now = readPosition()
        if linesChanged || styleChanged || playChanged || renderChanged || abs(now - drawingTime) > 0.18 {
            refreshFocus(at: now, animated: !linesChanged && !style.reduceMotion)
            drawingTime = now
            setNeedsDisplay()
        }
        schedule()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        if layout?.width != bounds.width {
            invalidateLayout()
            refreshFocus(at: readPosition(), animated: false)
            setNeedsDisplay()
        }
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        if window == nil {
            stopRendering()
        } else {
            drawingTime = readPosition()
            refreshFocus(at: drawingTime, animated: false)
            setNeedsDisplay()
            schedule()
        }
    }

    func stopRendering() {
        displayLink?.invalidate()
        displayLink = nil
        clockTarget = nil
        wakeTimer?.invalidate()
        wakeTimer = nil
        configuredFPS = 0
        lastTick = 0
        cancelBackgroundDrawing()
    }

    private func invalidateLayout() {
        cancelBackgroundDrawing()
        measuredBrowseHeights = nil
        blurLayoutID = UUID()
        blurCache.removeAllObjects()
        guard let style, bounds.width > 0 else {
            layout = nil
            return
        }
        let anchor = browseAnchor()
        layout = PlayerLyricCanvasLayout(lyrics: lyrics, style: style, width: bounds.width)
        browseSelected = -1
        if let anchor {
            ensureBrowseLayout(anchor: anchor)
        } else {
            browseCenters.removeAll(keepingCapacity: true)
        }
    }

    private func cancelBackgroundDrawing() {
        for task in blurTasks.values { task.cancel() }
        blurTasks.removeAll(keepingCapacity: true)
        browseMeasurementTask?.cancel()
        browseMeasurementTask = nil
    }

    private func buildTimeline() {
        visual = []
        lyricToVisual = []
        gapVisual = []
        let gaps = PlayerLyricTiming.interludes(in: sourceLyrics)
        let byLine = Dictionary(grouping: gaps, by: \.nextLineIndex)
        for index in lyrics.indices {
            for gap in byLine[index] ?? [] {
                gapVisual.append((visual.count, gap))
                visual.append(.gap(gap))
            }
            lyricToVisual.append(visual.count)
            visual.append(.lyric(index))
        }
    }

    private func refreshFocus(at time: Double, animated: Bool) {
        guard !lyrics.isEmpty, let style else { return }
        let index = style.untimed ? 0 : PlayerLyricTiming.activeIndex(in: lyrics, at: time) ?? 0
        let gap = style.untimed ? nil : gapVisual.first { time >= $0.1.start && time < $0.1.end }
        let visualIndex = gap?.0 ?? lyricToVisual[index]
        let selected = gap == nil ? lyricToVisual[index] : -1
        let oldFocus = focusVisual
        activeIndex = index
        activeGap = gap?.1
        focusVisual = visualIndex
        selectedVisual = selected
        let radius = visibleRadius
        if oldFocus < 0 || !animated {
            motion.snap(focus: visualIndex, selected: selected, count: visual.count, radius: radius)
        } else {
            motion.target(focus: visualIndex, selected: selected, count: visual.count, radius: radius, animated: true)
        }
    }

    private var visibleRadius: Int {
        max(5, Int(ceil(bounds.height / max(25, (style?.normalSize ?? 28) + (style?.rowGap ?? 36)))) + 3)
    }
    private var centerY: CGFloat {
        guard let style else { return bounds.midY }
        if style.untimed { return 32 }
        if style.accompanist {
            let rowHeight =
                lyrics.indices.contains(activeIndex)
                ? (layout?.height(activeIndex, active: true) ?? style.activeSize) : style.activeSize
            return min(bounds.height / 2, rowHeight / 2) + (bounds.height - min(bounds.height, rowHeight))
                * style.anchor
        }
        return bounds.midY
    }

    private func dynamicFrameNeeded(_ time: Double) -> Bool {
        guard let style else { return false }
        if transientMotion || abs(blurFactor - desiredBlur) > 0.005 { return true }
        guard playing, !style.untimed, !style.reduceMotion, lyrics.indices.contains(activeIndex) else { return false }
        if activeGap != nil || style.style == .neon || (outro != nil && activeIndex == lyrics.indices.last) {
            return true
        }
        let line = lyrics[activeIndex]
        if style.style == .standard || style.style == .accompanist {
            guard style.wordTiming, let words = line.words, !words.isEmpty else { return false }
            return time >= (words.first?.start ?? line.time)
                && time <= (words.map { $0.start + $0.duration }.max() ?? line.time) + 0.75
        }
        return time <= (layout?.endTime(activeIndex) ?? line.time + 5) + 0.8
    }

    private func schedule() {
        guard renderingActive, window != nil, !lyrics.isEmpty, let style else {
            stopRendering()
            return
        }
        let time = readPosition()
        if dynamicFrameNeeded(time) {
            wakeTimer?.invalidate()
            wakeTimer = nil
            let available = window?.screen.maximumFramesPerSecond ?? 60
            let cap = style.framesPerSecond > 0 && !transientMotion ? style.framesPerSecond : available
            let fps = Float(min(cap, available))
            if displayLink == nil {
                let target = ClockTarget(self)
                clockTarget = target
                let link = CADisplayLink(target: target, selector: #selector(ClockTarget.tick(_:)))
                link.preferredFrameRateRange = CAFrameRateRange(minimum: min(30, fps), maximum: fps, preferred: fps)
                configuredFPS = fps
                link.add(to: .main, forMode: .common)
                displayLink = link
            } else if configuredFPS != fps {
                configuredFPS = fps
                displayLink?.preferredFrameRateRange = CAFrameRateRange(
                    minimum: min(30, fps), maximum: fps, preferred: fps)
            }
            return
        }
        displayLink?.invalidate()
        displayLink = nil
        clockTarget = nil
        lastTick = 0
        guard !style.untimed && (playing || browsing && !dragging) else {
            wakeTimer?.invalidate()
            wakeTimer = nil
            return
        }
        if wakeTimer != nil { return }
        var boundary = 0.4
        if browsing, resumeAt > 0 { boundary = min(boundary, resumeAt - CACurrentMediaTime()) }
        if let next = lyrics.first(where: { $0.time > time })?.time {
            boundary = min(boundary, (next - time) / rate + 0.004)
        }
        if let next = gapVisual.lazy.map({ $0.1 }).flatMap({ [$0.start, $0.end] }).filter({ $0 > time }).min() {
            boundary = min(boundary, (next - time) / rate + 0.004)
        }
        if lyrics.indices.contains(activeIndex), let first = lyrics[activeIndex].words?.first, first.start > time {
            boundary = min(boundary, (first.start - time) / rate + 0.004)
        }
        let timer = Timer(timeInterval: max(0.016, boundary), repeats: false) { [weak self] _ in
            MainActor.assumeIsolated {
                guard let self else { return }
                self.wakeTimer = nil
                self.tick(CACurrentMediaTime())
            }
        }
        wakeTimer = timer
        RunLoop.main.add(timer, forMode: .common)
    }

    private func tick(_ timestamp: Double) {
        let dt = lastTick > 0 ? max(0.001, min(0.032, timestamp - lastTick)) : 0.016
        lastTick = timestamp
        let time = readPosition()
        refreshFocus(at: time, animated: !(style?.reduceMotion ?? false))
        drawingTime = time
        if !browsing { motion.step(dt) }
        advanceBrowse(dt: dt, now: timestamp)
        let targetBlur = desiredBlur
        if style?.reduceMotion == true {
            blurFactor = targetBlur
        } else if blurFactor < targetBlur {
            blurFactor = min(targetBlur, blurFactor + dt / 0.2)
        } else {
            blurFactor = max(targetBlur, blurFactor - dt / 0.2)
        }
        if pressAnimating {
            pressElapsed = min(pressDuration, pressElapsed + dt)
            let t = pressElapsed / pressDuration
            let tail = t - 1
            let progress = pressTarget > 0 ? 1 - tail * tail : 1 + tail * tail * (2.4 * tail + 1.4)
            pressValue = pressStart + (pressTarget - pressStart) * progress
            if !pressAnimating && pressTarget == 0 { pressedIndex = nil }
        }
        setNeedsDisplay()
        schedule()
    }

    override func draw(_ rect: CGRect) {
        guard let ctx = UIGraphicsGetCurrentContext(), let layout, let style, !visual.isEmpty, focusVisual >= 0 else {
            return
        }
        hits = []
        drawnCenters = [:]
        if browsing || style.untimed {
            ensureBrowseLayout()
            let lo = firstBrowseIndex(at: manualScroll - bounds.height - 100)
            let hi = firstBrowseIndex(at: manualScroll + bounds.height + 100)
            for i in lo..<max(lo, hi) {
                drawLyric(
                    ctx, index: i, y: centerY + browseCenters[i] - manualScroll, emphasis: 0,
                    selected: !style.untimed && i == activeIndex)
            }
        } else {
            let anchor = min(visual.count - 1, motion.anchor)
            let first = max(0, anchor - visibleRadius)
            let last = min(visual.count - 1, anchor + visibleRadius)
            var heights: [CGFloat] = []
            var expansions: [CGFloat] = []
            let interludeHeight = max(36, layout.font(style.normalSize).lineHeight)
            for i in first...last {
                switch visual[i] {
                case .lyric(let index):
                    let selected = i == selectedVisual
                    heights.append(layout.height(index, active: selected) + (selected ? style.activeExtraHeight : 0))
                    expansions.append(1)
                case .gap(let gap):
                    let value = gapVisibility(gap, style: style)
                    heights.append(interludeHeight * value)
                    expansions.append(value)
                }
            }
            var prefix = Array(repeating: 0.0, count: heights.count)
            if heights.count > 1 {
                for i in 1..<heights.count {
                    let gap: CGFloat
                    if case .gap = visual[first + i] { gap = style.rowGap * expansions[i] } else { gap = style.rowGap }
                    prefix[i] = prefix[i - 1] + (heights[i - 1] + heights[i]) / 2 + gap
                }
            }
            let stride = layout.font(style.activeSize).lineHeight + style.rowGap
            func yAt(_ value: Double) -> CGFloat {
                if value <= Double(first) { return (value - Double(first)) * stride }
                if value >= Double(last) { return (prefix.last ?? 0) + (value - Double(last)) * stride }
                let lower = Int(floor(value)) - first
                let t = value - floor(value)
                return prefix[lower] + (prefix[lower + 1] - prefix[lower]) * t
            }
            for i in first...last {
                let y = centerY + prefix[i - first] - yAt(motion.position(for: i))
                guard y > -stride * 2, y < bounds.height + stride * 2 else { continue }
                switch visual[i] {
                case .lyric(let index):
                    drawLyric(ctx, index: index, y: y, emphasis: motion.emphasis(for: i), selected: i == selectedVisual)
                case .gap(let gap):
                    if expansions[i - first] > 0.002 {
                        drawGap(ctx, gap: gap, y: y, visibility: expansions[i - first], style: style)
                    }
                }
            }
        }
        updateVoiceOverRows()
    }

    private func updateVoiceOverRows() {
        guard UIAccessibility.isVoiceOverRunning else { return }
        let visible = hits.filter { $0.rect.intersects(bounds) }
        let indices = visible.map(\.index)
        guard indices != accessibilityIndices else { return }
        accessibilityIndices = indices
        accessibilityElements = visible.map { hit in
            let element = AccessibleLine(accessibilityContainer: self)
            element.accessibilityLabel = lyrics[hit.index].text
            element.accessibilityTraits = hit.index == activeIndex ? [.button, .selected] : .button
            element.accessibilityFrameInContainerSpace = hit.rect.intersection(bounds)
            element.activateLine = { [weak self] in self?.activateLine(hit.index) }
            return element
        }
    }

    private func activateLine(_ index: Int) {
        if pureMode {
            restore()
            return
        }
        guard lyrics.indices.contains(index), style?.untimed != true else { return }
        interaction()
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        beginBrowse()
        seek(lyrics[index].time)
        refreshFocus(at: lyrics[index].time, animated: false)
        drawingTime = lyrics[index].time
        ensureBrowseLayout()
        if style?.reduceMotion == true {
            returning = false
            browsing = false
        } else {
            returning = true
            returnOmega = 10.5
            velocity = 0
        }
        resumeAt = 0
        setNeedsDisplay()
        schedule()
    }

    private func drawLyric(_ ctx: CGContext, index: Int, y: CGFloat, emphasis: Double, selected: Bool) {
        guard let layout, let style else { return }
        let block = layout.block(index, active: selected)
        let half = block.height / 2
        guard y + half > -80, y - half < bounds.height + 80 else { return }
        drawnCenters[index] = y
        let hit = CGRect(
            x: 0, y: y - half - style.rowGap * 0.35, width: bounds.width, height: block.height + style.rowGap * 0.7)
        hits.append(.init(index: index, rect: hit))
        ctx.saveGState()
        if pressedIndex == index && abs(pressValue) > 0.001 {
            let p = pressValue
            let scale = 1 - 0.045 * p
            ctx.translateBy(x: bounds.midX, y: y)
            ctx.scaleBy(x: scale, y: scale)
            ctx.translateBy(x: -bounds.midX, y: -y)
            ctx.setFillColor(UIColor.white.withAlphaComponent(0.18 * PlayerLyricMotionMath.clamp(p)).cgColor)
            ctx.addPath(
                UIBezierPath(
                    roundedRect: CGRect(
                        x: style.horizontalPadding - 12, y: y - half - 10,
                        width: bounds.width - 2 * style.horizontalPadding + 24, height: block.height + 20),
                    cornerRadius: 14
                ).cgPath)
            ctx.fillPath()
        }
        ctx.translateBy(x: layout.pivotX, y: y)
        let ratio = style.normalSize / max(1, style.activeSize)
        let scale: CGFloat
        if browsing || style.untimed || style.reduceMotion {
            scale = 1
        } else if style.accompanist {
            scale = 0.98 + 0.02 * emphasis
        } else {
            scale = selected ? ratio + (1 - ratio) * emphasis : 1 + (1 / ratio - 1) * emphasis
        }
        ctx.scaleBy(x: scale, y: scale)
        ctx.translateBy(x: -layout.pivotX, y: 0)
        if selected {
            if style.accompanist && style.parameters.additive { ctx.setBlendMode(.plusLighter) }
            if let outro, index == lyrics.indices.last {
                let tint = style.style == .neon ? LyricCanvasColor.color(style.parameters.accent) : style.highlightColor
                outroRenderer.draw(
                    in: ctx, block: block, outro: outro, time: drawingTime, tint: tint, reduceMotion: style.reduceMotion
                )
                ctx.restoreGState()
                return
            }
            if style.reduceMotion {
                let color = style.highlightColor
                let secondary = LyricCanvasColor.alpha(color, 0.88)
                for row in block.main { row.text.draw(in: ctx, x: row.x, baseline: row.baseline, color: color) }
                for row in block.secondary { row.text.draw(in: ctx, x: row.x, baseline: row.baseline, color: secondary) }
            } else {
                let effect = layout.effect(index)
                let end = layout.endTime(index)
                renderer.draw(
                    context: ctx, layout: effect, line: lyrics[index], end: end, time: drawingTime, style: style)
                renderer.secondary(
                    context: ctx, rows: block.secondary, effect: effect, line: lyrics[index], end: end,
                    time: drawingTime, style: style)
            }
        } else {
            let e = PlayerLyricMotionMath.clamp(emphasis)
            let tint =
                style.untimed ? UIColor.white : LyricCanvasColor.blend(style.normalColor, style.highlightColor, e)
            let distance = abs(index - activeIndex)
            let strength = max(1, min(6, style.blurStrength))
            let dist: Double = distance == 1 ? 0.85 : distance == 2 ? 1.55 : 2.25
            let blur: Double
            if style.accompanist {
                blur =
                    !style.reduceMotion && !style.untimed
                    ? Double(distance) * style.parameters.blur * (1 - e) * blurFactor : 0
            } else {
                blur =
                    style.inactiveBlur && !style.reduceMotion && !style.untimed && distance > 0
                    ? (0.7 + (strength - 1) * 0.45) * dist * (1 - e) * blurFactor : 0
            }
            if blur > 0.4, let mask = blurredMask(index: index, block: block, radius: min(24, blur)) {
                let pad: CGFloat = 14
                let target = CGRect(
                    x: 0, y: -block.height / 2 - pad, width: bounds.width, height: block.height + pad * 2)
                ctx.saveGState()
                ctx.translateBy(x: 0, y: target.maxY)
                ctx.scaleBy(x: 1, y: -1)
                let maskRect = CGRect(x: 0, y: 0, width: target.width, height: target.height)
                ctx.clip(to: maskRect, mask: mask)
                ctx.setFillColor(tint.cgColor)
                ctx.fill(maskRect)
                ctx.restoreGState()
            } else {
                for row in block.main { row.text.draw(in: ctx, x: row.x, baseline: row.baseline, color: tint) }
                for row in block.secondary { row.text.draw(in: ctx, x: row.x, baseline: row.baseline, color: tint) }
            }
        }
        ctx.restoreGState()
    }

    private func blurredMask(index: Int, block: LyricCanvasBlock, radius: Double) -> CGImage? {
        let quantized = (radius * 2).rounded() / 2
        let key = "\(index)-\(quantized)"
        if let cached = blurCache.object(forKey: key as NSString) { return cached.cgImage }
        let size = CGSize(width: bounds.width, height: block.height + 28)
        if renderingActive, blurTasks[key] == nil, blurTasks.count < 4, let layout,
           size.width > 0, size.width * size.height < 2_000_000,
           !block.main.isEmpty || !block.secondary.isEmpty
        {
            let scale = min(2, window?.screen.scale ?? 2)
            let input = PlayerLyricBlurRenderer.Input(
                key: "\(blurLayoutID)-\(index)", size: size, scale: scale,
                rows: block.main.map { .init(text: $0.text.text, font: block.font, x: $0.x, baseline: $0.baseline) }
                    + block.secondary.map {
                        .init(text: $0.text.text, font: layout.typography.normalSecondary, x: $0.x, baseline: $0.baseline)
                    })
            blurTasks[key] = Task { [weak self] in
                let blurred = await PlayerLyricBlurRenderer.shared.render(input, radius: quantized)
                guard !Task.isCancelled, let self else { return }
                blurTasks[key] = nil
                if let blurred {
                    blurCache.setObject(
                        UIImage(cgImage: blurred, scale: scale, orientation: .up),
                        forKey: key as NSString, cost: blurred.bytesPerRow * blurred.height)
                    if renderingActive { setNeedsDisplay() }
                }
            }
        }
        // 切句的中间半径复用相邻档位，当前帧不等待滤镜结果。
        return blurCache.object(forKey: "\(index)-\(quantized - 0.5)" as NSString)?.cgImage
            ?? blurCache.object(forKey: "\(index)-\(quantized + 0.5)" as NSString)?.cgImage
    }

    private func gapVisibility(_ gap: PlayerLyricInterlude, style: PlayerLyricCanvasStyle) -> Double {
        guard activeGap == gap, drawingTime >= gap.start, drawingTime < gap.end else { return 0 }
        if style.reduceMotion { return 1 }
        return PlayerLyricMotionMath.smooth(min((drawingTime - gap.start) / 0.48, (gap.end - drawingTime) / 0.42))
    }

    private func drawGap(
        _ ctx: CGContext, gap: PlayerLyricInterlude, y: CGFloat, visibility: Double, style: PlayerLyricCanvasStyle
    ) {
        guard let layout else { return }
        let elapsed = drawingTime - gap.start
        let progress = PlayerLyricMotionMath.clamp(elapsed / max(0.001, gap.end - gap.start - 0.65))
        let n = style.accompanist ? max(0, style.parameters.dotsCount) : 3
        guard n > 0 else { return }
        let radius = style.accompanist ? style.parameters.dotsSize / 2 : 5.5
        let stride = style.accompanist ? style.parameters.dotsSize + style.parameters.dotsSpacing : 20
        let half = radius + Double(n - 1) * stride / 2
        let x = layout.pivotX + (style.alignment == .leading ? half : style.alignment == .trailing ? -half : 0)
        let wave = 0.5 - 0.5 * cos(elapsed / 3 * 2 * .pi)
        let scale = style.reduceMotion ? 1 : (0.88 + 0.34 * wave) * (0.72 + 0.28 * visibility)
        let tint = style.accompanist ? LyricCanvasColor.color(style.parameters.dotsColor) : UIColor.white
        ctx.saveGState()
        ctx.translateBy(x: x, y: y)
        ctx.scaleBy(x: scale, y: scale)
        for i in 0..<n {
            let bright = PlayerLyricMotionMath.smooth(progress * Double(n) - Double(i))
            ctx.setFillColor(tint.withAlphaComponent(visibility * (0.25 + 0.75 * bright)).cgColor)
            let cx = (Double(i) - Double(n - 1) / 2) * stride
            ctx.fillEllipse(in: CGRect(x: cx - radius, y: -radius, width: 2 * radius, height: 2 * radius))
        }
        ctx.restoreGState()
    }

    private func browseAnchor() -> (index: Int, offset: Double)? {
        guard browsing, !browseCenters.isEmpty, browseCenters.count == lyrics.count else { return nil }
        let next = min(browseCenters.count - 1, firstBrowseIndex(at: manualScroll))
        let previous = max(0, next - 1)
        let index =
            abs(browseCenters[next] - manualScroll) < abs(browseCenters[previous] - manualScroll) ? next : previous
        return (index, manualScroll - browseCenters[index])
    }

    private func ensureBrowseLayout(anchor: (index: Int, offset: Double)? = nil) {
        guard let layout, let style else { return }
        if measuredBrowseHeights == nil, browseMeasurementTask == nil, renderingActive,
           lyrics.count > visibleRadius * 2
        {
            measureBrowseHeights(using: layout)
        }
        if browseCenters.count == lyrics.count && browseSelected == activeIndex { return }
        let previous = anchor ?? browseAnchor()
        browseCenters.removeAll(keepingCapacity: true)
        let typography = layout.typography
        let normalHeight = typography.metrics(main: 1, secondary: 0, active: false).height
        let normalHeightWithSecondary = typography.metrics(main: 1, secondary: 1, active: false).height
        let requiresEstimate = measuredBrowseHeights == nil && lyrics.count > visibleRadius * 2
        var lastHeight = 0.0
        for i in lyrics.indices {
            let selected = (!style.untimed && i == activeIndex)
            let rowHeight: Double
            if let measurement = measuredBrowseHeights?[i] {
                rowHeight = selected ? measurement.active : measurement.normal
            } else if requiresEstimate && abs(i - activeIndex) > visibleRadius {
                rowHeight = layout.cachedHeight(i, active: false)
                    ?? (style.secondary.text(in: lyrics[i])?.isEmpty == false ? normalHeightWithSecondary : normalHeight)
            } else {
                rowHeight = layout.height(i, active: selected)
            }
            let height = rowHeight + (selected ? style.activeExtraHeight : 0)
            if i == 0 {
                browseCenters.append(style.untimed ? height / 2 : 0)
            } else {
                browseCenters.append(browseCenters[i - 1] + (lastHeight + height) / 2 + style.rowGap)
            }
            lastHeight = height
        }
        if let previous, browseCenters.indices.contains(previous.index) {
            let next = browseCenters[previous.index] + previous.offset
            rawScroll += next - manualScroll
            manualScroll = next
        }
        browseSelected = activeIndex
    }

    private func measureBrowseHeights(using layout: PlayerLyricCanvasLayout) {
        let typography = layout.typography
        let lines = lyrics
        let measurement = Task.detached(priority: .userInitiated) { typography.measure(lines) }
        browseMeasurementTask = Task { [weak self, weak layout] in
            let heights = await withTaskCancellationHandler {
                await measurement.value
            } onCancel: {
                measurement.cancel()
            }
            guard !Task.isCancelled, let self, self.layout === layout else { return }
            browseMeasurementTask = nil
            guard heights.count == lyrics.count else { return }
            measuredBrowseHeights = heights
            browseSelected = -1
            if renderingActive, browsing || style?.untimed == true {
                ensureBrowseLayout()
                setNeedsDisplay()
            }
        }
    }

    private func firstBrowseIndex(at value: Double) -> Int {
        var lo = 0
        var hi = browseCenters.count
        while lo < hi {
            let mid = lo + (hi - lo) / 2
            if browseCenters[mid] < value { lo = mid + 1 } else { hi = mid }
        }
        return lo
    }

    private func beginBrowse() {
        ensureBrowseLayout()
        if !browsing {
            let baseline = browseCenters.indices.contains(activeIndex) ? browseCenters[activeIndex] : 0
            manualScroll = baseline - (drawnCenters[activeIndex] ?? centerY) + centerY
            rawScroll = manualScroll
            browsing = true
        }
        flinging = false
        returning = false
        velocity = 0
        resumeAt = 0
    }

    private var maxScroll: Double { browseCenters.last ?? 0 }

    private func rubber(_ value: Double) -> Double {
        let boundary = value < 0 ? 0 : maxScroll
        guard value < 0 || value > maxScroll else { return value }
        let d = value - boundary
        let dimension = max(1, bounds.height)
        let result = (0.55 * abs(d) * dimension) / (dimension + 0.55 * abs(d))
        return boundary + (d < 0 ? -result : result)
    }

    override func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
        guard let pan = gestureRecognizer as? UIPanGestureRecognizer else { return true }
        let velocity = pan.velocity(in: self)
        return abs(velocity.y) >= abs(velocity.x)
    }

    @objc private func handlePan(_ pan: UIPanGestureRecognizer) {
        switch pan.state {
        case .began:
            interaction()
            scrollState(true)
            beginBrowse()
            dragging = true
            setPress(false)
            lastPanY = 0
            fallthrough
        case .changed:
            let dy = pan.translation(in: self).y - lastPanY
            lastPanY = pan.translation(in: self).y
            rawScroll -= dy
            manualScroll = rubber(rawScroll)
            setNeedsDisplay()
            schedule()
        case .ended, .cancelled, .failed:
            dragging = false
            rawScroll = manualScroll
            velocity = pan.state == .ended ? PlayerLyricMotionMath.clamp(-pan.velocity(in: self).y, -12000, 12000) : 0
            flinging = abs(velocity) > 12 || manualScroll < 0 || manualScroll > maxScroll
            if !flinging {
                scrollState(false)
                resumeAt = CACurrentMediaTime() + 3
            }
            schedule()
        default: break
        }
    }

    private func advanceBrowse(dt: Double, now: Double) {
        guard browsing else { return }
        if dragging { return }
        ensureBrowseLayout()
        let steps = max(1, Int(ceil(dt * 240)))
        let sub = dt / Double(steps)
        if flinging {
            for _ in 0..<steps {
                if manualScroll < 0 || manualScroll > maxScroll {
                    let boundary = manualScroll < 0 ? 0 : maxScroll
                    let outward = (manualScroll < 0 && velocity < 0) || (manualScroll > maxScroll && velocity > 0)
                    if outward {
                        velocity *= pow(0.985, sub * 1000)
                        manualScroll += velocity * sub
                        let limit = max(120, bounds.height * 0.28)
                        if abs(manualScroll - boundary) > limit {
                            manualScroll = boundary + (manualScroll < boundary ? -limit : limit)
                            velocity = 0
                        }
                    } else {
                        velocity += (-196 * (manualScroll - boundary) - 28 * velocity) * sub
                        manualScroll += velocity * sub
                    }
                } else {
                    velocity *= pow(0.998, sub * 1000)
                    manualScroll += velocity * sub
                }
            }
            if manualScroll >= (-0.5) && manualScroll <= maxScroll + 0.5 && abs(velocity) < 12 {
                manualScroll = PlayerLyricMotionMath.clamp(manualScroll, 0, maxScroll)
                velocity = 0
                flinging = false
                resumeAt = now + 3
                scrollState(false)
            }
        } else if returning {
            guard browseCenters.indices.contains(activeIndex) else {
                returning = false
                browsing = false
                return
            }
            let target = browseCenters[activeIndex]
            let omega = returnOmega
            for _ in 0..<steps {
                velocity += (-omega * omega * (manualScroll - target) - 2 * 0.96 * omega * velocity) * sub
                manualScroll += velocity * sub
            }
            if abs(manualScroll - target) < 0.6 && abs(velocity) < 12 {
                manualScroll = target
                velocity = 0
                returning = false
                browsing = false
                resumeAt = 0
                motion.snap(focus: focusVisual, selected: selectedVisual, count: visual.count, radius: visibleRadius)
            }
        } else if style?.untimed != true && resumeAt > 0 && now >= resumeAt {
            if style?.reduceMotion == true {
                browsing = false
                motion.snap(focus: focusVisual, selected: selectedVisual, count: visual.count, radius: visibleRadius)
            } else {
                returning = true
                returnOmega = 7.8
                velocity = 0
            }
            resumeAt = 0
        }
        rawScroll = manualScroll
    }

    private func setPress(_ pressed: Bool) {
        guard pressedIndex != nil else { return }
        let target = pressed ? 1.0 : 0.0
        guard target != pressTarget || !pressAnimating else { return }
        pressStart = pressValue
        pressTarget = target
        pressElapsed = 0
        if style?.reduceMotion == true {
            pressDuration = 0
            pressValue = target
            if !pressed { pressedIndex = nil }
            setNeedsDisplay()
        } else {
            pressDuration = pressed ? (style?.accompanist == true ? 0.1 : 0.11) : 0.22
        }
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let point = touches.first?.location(in: self) else { return }
        if flinging {
            flinging = false
            velocity = 0
            rawScroll = manualScroll
            resumeAt = CACurrentMediaTime() + 3
            scrollState(false)
        }
        if returning {
            returning = false
            velocity = 0
            rawScroll = manualScroll
            resumeAt = CACurrentMediaTime() + 3
        }
        if !pureMode {
            pressedIndex = hits.first { $0.rect.contains(point) }?.index
            if pressedIndex != nil { setPress(true) }
            schedule()
        }
    }
    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        setPress(false)
        schedule()
    }
    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        setPress(false)
        guard let point = touches.first?.location(in: self) else { return }
        if pureMode {
            restore()
            return
        }
        guard let hit = hits.first(where: { $0.rect.contains(point) }), lyrics.indices.contains(hit.index),
            style?.untimed != true
        else {
            schedule()
            return
        }
        activateLine(hit.index)
    }
}

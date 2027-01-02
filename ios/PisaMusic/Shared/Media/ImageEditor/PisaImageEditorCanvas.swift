import SwiftUI
import UIKit
import CoreGraphics

/// 编辑器画布状态控制器，窗口销毁时可明确释放当前工作图。
@Observable
final class PisaImageEditorCanvasController {
    var toolMode: PisaImageEditorTool = .none {
        didSet { if oldValue != toolMode { canvasView?.setToolMode(toolMode) } }
    }
    var doodleColorHex: UInt32 = PisaImageEditorPalette.doodleColors[PisaImageEditorPalette.defaultDoodleColorIndex] {
        didSet { canvasView?.doodleColorHex = doodleColorHex }
    }
    var doodleWidthFraction: CGFloat = PisaImageEditorPalette.defaultDoodleWidthFraction {
        didSet { canvasView?.doodleWidthFraction = doodleWidthFraction }
    }
    var mosaicWidthFraction: CGFloat = PisaImageEditorPalette.mosaicWidthFractions[PisaImageEditorPalette.defaultMosaicLevel] {
        didSet { canvasView?.mosaicWidthFraction = mosaicWidthFraction }
    }
    var cropAspectRatio: PisaCropAspectRatio = .free {
        didSet { canvasView?.cropAspectRatio = cropAspectRatio }
    }

    private(set) var canUndo = false
    private(set) var isEdited = false
    private(set) var historyRevision: UUID?
    @ObservationIgnored private var snapshot: PisaImageEditSnapshot?
    @ObservationIgnored weak var canvasView: PisaImageEditorCanvasUIView? {
        didSet {
            guard let canvasView else { return }
            canvasView.doodleColorHex = doodleColorHex
            canvasView.doodleWidthFraction = doodleWidthFraction
            canvasView.mosaicWidthFraction = mosaicWidthFraction
            canvasView.cropAspectRatio = cropAspectRatio
            canvasView.setToolMode(toolMode)
            canvasView.onStateChanged = { [weak self, weak canvasView] in
                guard let self, self.canvasView === canvasView else { return }
                self.accept(canvasView?.exportSnapshot())
            }
            if let snapshot { canvasView.bindSnapshot(snapshot) }
        }
    }

    private func accept(_ next: PisaImageEditSnapshot?) {
        snapshot = next
        let nextCanUndo = next?.history.canUndo == true
        let nextIsEdited = next?.isEdited == true
        if canUndo != nextCanUndo { canUndo = nextCanUndo }
        if isEdited != nextIsEdited { isEdited = nextIsEdited }
        if historyRevision != next?.history.revision { historyRevision = next?.history.revision }
    }

    func bindSnapshot(_ snapshot: PisaImageEditSnapshot) {
        accept(snapshot)
        canvasView?.bindSnapshot(snapshot)
    }

    func exportHistory() -> PisaImageEditHistory? { snapshot?.history }

    func clear() {
        canvasView?.clear()
        accept(nil)
    }

    @discardableResult
    func undo() async throws -> Bool { try await canvasView?.undo() ?? false }

    @discardableResult
    func resetToOriginal() async throws -> Bool { try await canvasView?.resetToOriginal() ?? false }

    func resetCropBox() { canvasView?.resetCropBox() }

    @discardableResult
    func rotateClockwise90() async throws -> Bool { try await canvasView?.rotateClockwise90() ?? false }

    @discardableResult
    func applyCurrentCrop() async throws -> Bool { try await canvasView?.applyCurrentCrop() ?? false }
}

/// 通用图片编辑 UIKit 画布：涂鸦、马赛克透明遮罩、自由/固定比例裁剪九宫格与 90° 旋转。
final class PisaImageEditorCanvasUIView: UIView {
    var onStateChanged: (() -> Void)?
    var doodleColorHex: UInt32 = PisaImageEditorPalette.doodleColors[PisaImageEditorPalette.defaultDoodleColorIndex]
    var doodleWidthFraction: CGFloat = PisaImageEditorPalette.defaultDoodleWidthFraction
    var mosaicWidthFraction: CGFloat = PisaImageEditorPalette.mosaicWidthFractions[PisaImageEditorPalette.defaultMosaicLevel]
    var cropAspectRatio: PisaCropAspectRatio = .free {
        didSet {
            if toolMode == .crop {
                resetCropBox()
            }
        }
    }

    private var toolMode: PisaImageEditorTool = .none
    private var snapshot: PisaImageEditSnapshot?
    private var workingImage: CGImage? { snapshot?.workingImage }
    private var mosaicImage: CGImage? { snapshot?.mosaicImage }
    private var strokes: [PisaNormalizedStroke] { snapshot?.strokes ?? [] }

    private var previewTask: Task<Void, Never>?
    private var cachedLayers: PisaImageStrokeLayers?
    private var cachedStrokeCount = 0

    private var cropRect = PisaNormalizedCropRect()
    private var activeCropHandle: PisaCropDragHandle = .none
    private var cropDragStartRect = PisaNormalizedCropRect()
    private var dragStartPoint: CGPoint = .zero

    private var activePoints: [PisaNormalizedPoint] = []
    private var imageRect: CGRect = .zero

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .clear
        isMultipleTouchEnabled = false
        contentMode = .redraw
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit { previewTask?.cancel() }

    private var currentImageAspect: CGFloat {
        guard let img = workingImage, img.height > 0 else { return 1 }
        return CGFloat(img.width) / CGFloat(img.height)
    }

    func setToolMode(_ mode: PisaImageEditorTool) {
        toolMode = mode
        if mode == .crop {
            cropRect = PisaImageEditorMath.initialCropRect(imageAspect: currentImageAspect, targetAspect: cropAspectRatio.ratio)
        }
        activePoints.removeAll()
        activeCropHandle = .none
        setNeedsDisplay()
    }

    func bindSnapshot(_ next: PisaImageEditSnapshot) {
        invalidatePreview()
        snapshot = next
        cropRect = PisaImageEditorMath.initialCropRect(imageAspect: currentImageAspect, targetAspect: cropAspectRatio.ratio)
        activePoints.removeAll()
        activeCropHandle = .none
        computeImageRect()
        schedulePreview()
        setNeedsDisplay()
        onStateChanged?()
    }

    func clear() {
        invalidatePreview()
        snapshot = nil
        activePoints.removeAll()
        activeCropHandle = .none
        imageRect = .zero
        setNeedsDisplay()
        onStateChanged?()
    }

    func exportSnapshot() -> PisaImageEditSnapshot? { snapshot }

    func undo() async throws -> Bool {
        guard var current = snapshot else { return false }
        let revision = current.history.revision
        guard let operation = current.history.undo() else { return false }
        switch operation {
        case .stroke:
            if !current.strokes.isEmpty { current.strokes.removeLast() }
            bindSnapshot(current)
        case .rotateClockwise90, .crop:
            let history = current.history
            let initial = current.initialImage
            let replayed = try await ImageProcessingTask.run {
                try PisaImageEditorRenderer.replay(initial: initial, history: history)
            }
            try requireCurrent(revision)
            bindSnapshot(replayed)
        }
        return true
    }

    func resetToOriginal() async throws -> Bool {
        guard let current = snapshot, current.isEdited else { return false }
        let initial = current.initialImage
        var resetHistory = current.history
        resetHistory.resetEdits()
        let history = resetHistory
        let replayed = try await ImageProcessingTask.run {
            try PisaImageEditorRenderer.replay(initial: initial, history: history)
        }
        try requireCurrent(current.history.revision)
        bindSnapshot(replayed)
        return true
    }

    func resetCropBox() {
        cropRect = PisaImageEditorMath.initialCropRect(imageAspect: currentImageAspect, targetAspect: cropAspectRatio.ratio)
        setNeedsDisplay()
    }

    func rotateClockwise90() async throws -> Bool {
        try await applyGeometry(.rotateClockwise90)
    }

    func applyCurrentCrop() async throws -> Bool {
        guard let base = workingImage else { return false }
        let aspect = cropAspectRatio.ratio
        let bounds = PisaImageEditorMath.toPixelCropBounds(rect: cropRect, pixelWidth: base.width, pixelHeight: base.height,
                                                           lockedAspect: aspect)
        if bounds.width == CGFloat(base.width), bounds.height == CGFloat(base.height) { return false }
        return try await applyGeometry(.crop(cropRect, aspect: aspect))
    }

    private func applyGeometry(_ operation: PisaImageEditOperation) async throws -> Bool {
        guard var current = snapshot else { return false }
        let revision = current.history.revision
        let base = current.workingImage
        let strokes = current.strokes
        let (changed, mosaic) = try await ImageProcessingTask.run {
            let changed = try PisaImageEditorRenderer.applyGeometry(operation, base: base, strokes: strokes)
            guard let mosaic = PisaImageEditorRenderer.makePixelatedImage(from: changed) else { throw APIError.imageCompression }
            return (changed, mosaic)
        }
        try requireCurrent(revision)
        current.workingImage = changed
        current.mosaicImage = mosaic
        current.strokes.removeAll()
        current.history.append(operation)
        bindSnapshot(current)
        return true
    }

    private func requireCurrent(_ revision: UUID) throws {
        try Task.checkCancellation()
        guard snapshot?.history.revision == revision else { throw CancellationError() }
    }

    private func invalidatePreview() {
        previewTask?.cancel()
        previewTask = nil
        cachedLayers = nil
        cachedStrokeCount = 0
    }

    private func schedulePreview() {
        previewTask?.cancel()
        guard let current = snapshot, !current.strokes.isEmpty else { return }
        let revision = current.history.revision
        let width = current.workingImage.width
        let height = current.workingImage.height
        let mosaic = current.mosaicImage
        let strokes = current.strokes
        previewTask = Task { [weak self] in
            do {
                let layers = try await ImageProcessingTask.run {
                    try PisaImageEditorRenderer.previewLayers(width: width, height: height, strokes: strokes, mosaic: mosaic)
                }
                guard let self, !Task.isCancelled, self.snapshot?.history.revision == revision else { return }
                self.cachedLayers = layers
                self.cachedStrokeCount = strokes.count
                self.setNeedsDisplay()
            } catch {
                // 未缓存的笔画仍由画布绘制。
            }
        }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        computeImageRect()
    }

    private func computeImageRect() {
        guard let img = workingImage, bounds.width > 0, bounds.height > 0, img.width > 0, img.height > 0 else {
            imageRect = .zero
            return
        }
        let pad: CGFloat = 16
        let availW = max(1, bounds.width - pad * 2)
        let availH = max(1, bounds.height - pad * 2)
        let scale = min(availW / CGFloat(img.width), availH / CGFloat(img.height))
        let drawW = CGFloat(img.width) * scale
        let drawH = CGFloat(img.height) * scale
        imageRect = CGRect(
            x: (bounds.width - drawW) * 0.5,
            y: (bounds.height - drawH) * 0.5,
            width: drawW,
            height: drawH
        )
    }

    // MARK: - 绘制

    override func draw(_ rect: CGRect) {
        guard let base = workingImage, let ctx = UIGraphicsGetCurrentContext() else { return }
        if imageRect.isEmpty { computeImageRect() }
        guard !imageRect.isEmpty else { return }

        // 1. 工作底图（UIKit 坐标 y 向下，绘制 CGImage 需局部翻转）
        drawCGImage(base, in: imageRect, context: ctx, interpolation: .high)

        let shortSide = min(imageRect.width, imageRect.height)
        let pending = strokes.dropFirst(cachedStrokeCount)

        // 2. 马赛克透明层
        if let cached = cachedLayers?.mosaic {
            drawCGImage(cached, in: imageRect, context: ctx, interpolation: .none)
        }
        let activeMosaic = toolMode == .mosaic && !activePoints.isEmpty
        let mosaicStrokes = pending.filter(\.isMosaic)
        if (activeMosaic || !mosaicStrokes.isEmpty), let mosaic = mosaicImage {
            ctx.saveGState()
            ctx.beginTransparencyLayer(in: imageRect, auxiliaryInfo: nil)
            ctx.setStrokeColor(UIColor.white.cgColor)
            ctx.setFillColor(UIColor.white.cgColor)
            ctx.setLineCap(.round)
            ctx.setLineJoin(.round)
            for stroke in mosaicStrokes {
                PisaImageEditorRenderer.drawNormalizedStroke(
                    stroke, in: ctx, origin: imageRect.origin,
                    width: imageRect.width, height: imageRect.height, shortSide: shortSide
                )
            }
            if activeMosaic {
                let preview = PisaNormalizedStroke(isMosaic: true, colorHex: 0xFFFFFF, widthFraction: mosaicWidthFraction, points: activePoints)
                PisaImageEditorRenderer.drawNormalizedStroke(
                    preview, in: ctx, origin: imageRect.origin,
                    width: imageRect.width, height: imageRect.height, shortSide: shortSide
                )
            }
            ctx.setBlendMode(.sourceIn)
            drawCGImage(mosaic, in: imageRect, context: ctx, interpolation: .none)
            ctx.endTransparencyLayer()
            ctx.restoreGState()
        }

        // 3. 涂鸦层
        if let cached = cachedLayers?.doodle {
            drawCGImage(cached, in: imageRect, context: ctx, interpolation: .high)
        }
        ctx.saveGState()
        ctx.setLineCap(.round)
        ctx.setLineJoin(.round)
        for stroke in pending where !stroke.isMosaic {
            let color = uiColor(fromHex: stroke.colorHex)
            ctx.setStrokeColor(color.cgColor)
            ctx.setFillColor(color.cgColor)
            PisaImageEditorRenderer.drawNormalizedStroke(
                stroke, in: ctx, origin: imageRect.origin,
                width: imageRect.width, height: imageRect.height, shortSide: shortSide
            )
        }
        if toolMode == .doodle && !activePoints.isEmpty {
            let color = uiColor(fromHex: doodleColorHex)
            ctx.setStrokeColor(color.cgColor)
            ctx.setFillColor(color.cgColor)
            let preview = PisaNormalizedStroke(isMosaic: false, colorHex: doodleColorHex, widthFraction: doodleWidthFraction, points: activePoints)
            PisaImageEditorRenderer.drawNormalizedStroke(
                preview, in: ctx, origin: imageRect.origin,
                width: imageRect.width, height: imageRect.height, shortSide: shortSide
            )
        }
        ctx.restoreGState()

        // 4. 裁剪框与暗色遮罩
        if toolMode == .crop {
            drawCropOverlay(in: ctx)
        }
    }

    private func drawCGImage(_ image: CGImage, in targetRect: CGRect, context ctx: CGContext, interpolation: CGInterpolationQuality) {
        ctx.saveGState()
        ctx.interpolationQuality = interpolation
        ctx.translateBy(x: targetRect.minX, y: targetRect.maxY)
        ctx.scaleBy(x: 1, y: -1)
        ctx.draw(image, in: CGRect(origin: .zero, size: targetRect.size))
        ctx.restoreGState()
    }

    private func drawCropOverlay(in ctx: CGContext) {
        let l = imageRect.minX + cropRect.left * imageRect.width
        let t = imageRect.minY + cropRect.top * imageRect.height
        let r = imageRect.minX + cropRect.right * imageRect.width
        let b = imageRect.minY + cropRect.bottom * imageRect.height
        let w = r - l
        let h = b - t

        // 四周暗色遮罩
        ctx.saveGState()
        ctx.setFillColor(UIColor.black.withAlphaComponent(0.65).cgColor)
        ctx.fill(CGRect(x: imageRect.minX, y: imageRect.minY, width: imageRect.width, height: t - imageRect.minY))
        ctx.fill(CGRect(x: imageRect.minX, y: b, width: imageRect.width, height: imageRect.maxY - b))
        ctx.fill(CGRect(x: imageRect.minX, y: t, width: l - imageRect.minX, height: h))
        ctx.fill(CGRect(x: r, y: t, width: imageRect.maxX - r, height: h))

        // 九宫格辅助线
        ctx.setStrokeColor(UIColor.white.withAlphaComponent(0.45).cgColor)
        ctx.setLineWidth(0.8)
        ctx.beginPath()
        ctx.move(to: CGPoint(x: l + w / 3, y: t))
        ctx.addLine(to: CGPoint(x: l + w / 3, y: b))
        ctx.move(to: CGPoint(x: l + w * 2 / 3, y: t))
        ctx.addLine(to: CGPoint(x: l + w * 2 / 3, y: b))
        ctx.move(to: CGPoint(x: l, y: t + h / 3))
        ctx.addLine(to: CGPoint(x: r, y: t + h / 3))
        ctx.move(to: CGPoint(x: l, y: t + h * 2 / 3))
        ctx.addLine(to: CGPoint(x: r, y: t + h * 2 / 3))
        ctx.strokePath()

        // 裁剪框主边框
        ctx.setStrokeColor(UIColor.white.cgColor)
        ctx.setLineWidth(1.5)
        ctx.stroke(CGRect(x: l, y: t, width: w, height: h))

        // 四角加粗 L 型手柄
        let cornerLen = min(20, min(w, h) * 0.35)
        ctx.setLineWidth(3.5)
        ctx.setLineCap(.square)
        ctx.beginPath()
        ctx.move(to: CGPoint(x: l, y: t + cornerLen)); ctx.addLine(to: CGPoint(x: l, y: t)); ctx.addLine(to: CGPoint(x: l + cornerLen, y: t))
        ctx.move(to: CGPoint(x: r - cornerLen, y: t)); ctx.addLine(to: CGPoint(x: r, y: t)); ctx.addLine(to: CGPoint(x: r, y: t + cornerLen))
        ctx.move(to: CGPoint(x: l, y: b - cornerLen)); ctx.addLine(to: CGPoint(x: l, y: b)); ctx.addLine(to: CGPoint(x: l + cornerLen, y: b))
        ctx.move(to: CGPoint(x: r - cornerLen, y: b)); ctx.addLine(to: CGPoint(x: r, y: b)); ctx.addLine(to: CGPoint(x: r, y: b - cornerLen))
        ctx.strokePath()
        ctx.restoreGState()
    }

    // MARK: - 触摸交互

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard workingImage != nil, !imageRect.isEmpty, let point = touches.first?.location(in: self) else { return }
        switch toolMode {
        case .doodle, .mosaic:
            guard imageRect.contains(point) else { return }
            activePoints = [toNormalizedPoint(point)]
            setNeedsDisplay()
        case .crop:
            let handle = hitTestCropHandle(point)
            guard handle != .none else { return }
            activeCropHandle = handle
            dragStartPoint = point
            cropDragStartRect = cropRect
        case .none:
            break
        }
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard workingImage != nil, !imageRect.isEmpty, let point = touches.first?.location(in: self) else { return }
        switch toolMode {
        case .doodle, .mosaic:
            guard let last = activePoints.last else { return }
            let next = toNormalizedPoint(point)
            if hypot(next.x - last.x, next.y - last.y) >= 0.002 {
                activePoints.append(next)
                setNeedsDisplay()
            }
        case .crop:
            guard activeCropHandle != .none else { return }
            let dxNorm = (point.x - dragStartPoint.x) / max(1, imageRect.width)
            let dyNorm = (point.y - dragStartPoint.y) / max(1, imageRect.height)
            cropRect = PisaImageEditorMath.adjustCropRect(
                start: cropDragStartRect,
                handle: activeCropHandle,
                dxNorm: dxNorm,
                dyNorm: dyNorm,
                imageAspect: currentImageAspect,
                lockedAspect: cropAspectRatio.ratio
            )
            setNeedsDisplay()
        case .none:
            break
        }
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        finishTouch()
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        finishTouch()
    }

    private func finishTouch() {
        switch toolMode {
        case .doodle, .mosaic:
            guard !activePoints.isEmpty else { return }
            let isMosaic = toolMode == .mosaic
            let stroke = PisaNormalizedStroke(
                isMosaic: isMosaic,
                colorHex: isMosaic ? 0xFFFFFF : doodleColorHex,
                widthFraction: isMosaic ? mosaicWidthFraction : doodleWidthFraction,
                points: activePoints
            )
            snapshot?.strokes.append(stroke)
            snapshot?.history.append(.stroke(stroke))
            activePoints.removeAll()
            schedulePreview()
            setNeedsDisplay()
            onStateChanged?()
        case .crop:
            activeCropHandle = .none
        case .none:
            break
        }
    }

    private func hitTestCropHandle(_ point: CGPoint) -> PisaCropDragHandle {
        let l = imageRect.minX + cropRect.left * imageRect.width
        let t = imageRect.minY + cropRect.top * imageRect.height
        let r = imageRect.minX + cropRect.right * imageRect.width
        let b = imageRect.minY + cropRect.bottom * imageRect.height
        let slop: CGFloat = 26

        func near(_ px: CGFloat, _ py: CGFloat) -> Bool {
            abs(point.x - px) <= slop && abs(point.y - py) <= slop
        }
        if near(l, t) { return .topLeft }
        if near(r, t) { return .topRight }
        if near(l, b) { return .bottomLeft }
        if near(r, b) { return .bottomRight }
        if abs(point.x - l) <= slop && point.y >= t && point.y <= b { return .left }
        if abs(point.x - r) <= slop && point.y >= t && point.y <= b { return .right }
        if abs(point.y - t) <= slop && point.x >= l && point.x <= r { return .top }
        if abs(point.y - b) <= slop && point.x >= l && point.x <= r { return .bottom }
        if point.x >= l && point.x <= r && point.y >= t && point.y <= b { return .move }
        return .none
    }

    private func toNormalizedPoint(_ point: CGPoint) -> PisaNormalizedPoint {
        PisaNormalizedPoint(
            x: PisaImageEditorMath.clamp((point.x - imageRect.minX) / max(1, imageRect.width), min: 0, max: 1),
            y: PisaImageEditorMath.clamp((point.y - imageRect.minY) / max(1, imageRect.height), min: 0, max: 1)
        )
    }

    private func uiColor(fromHex hex: UInt32) -> UIColor {
        UIColor(
            red: CGFloat((hex >> 16) & 0xFF) / 255.0,
            green: CGFloat((hex >> 8) & 0xFF) / 255.0,
            blue: CGFloat(hex & 0xFF) / 255.0,
            alpha: 1
        )
    }
}

struct PisaImageEditorCanvasRepresentable: UIViewRepresentable {
    let controller: PisaImageEditorCanvasController

    func makeUIView(context: Context) -> PisaImageEditorCanvasUIView {
        let view = PisaImageEditorCanvasUIView()
        controller.canvasView = view
        return view
    }

    func updateUIView(_ uiView: PisaImageEditorCanvasUIView, context: Context) {
        if controller.canvasView !== uiView {
            controller.canvasView = uiView
        }
    }

    static func dismantleUIView(_ uiView: PisaImageEditorCanvasUIView, coordinator: ()) {
        uiView.onStateChanged = nil
        uiView.clear()
    }
}

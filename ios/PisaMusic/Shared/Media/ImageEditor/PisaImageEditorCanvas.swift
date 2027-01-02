import SwiftUI
import UIKit
import CoreGraphics

/// 单张图片的编辑快照（便于多图切换时保存/恢复每张图的独立编辑态）。
nonisolated struct PisaImageEditSnapshot: Sendable {
    let initialImage: CGImage
    var workingImage: CGImage
    var strokes: [PisaNormalizedStroke]
    var hasBaseChanges: Bool

    var isEdited: Bool {
        hasBaseChanges || !strokes.isEmpty
    }
}

/// 编辑器画布状态控制器，供 SwiftUI 工具栏驱动 UIKit 画布。
@Observable
final class PisaImageEditorCanvasController {
    var toolMode: PisaImageEditorTool = .none {
        didSet {
            guard oldValue != toolMode else { return }
            canvasView?.setToolMode(toolMode)
        }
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
    @ObservationIgnored private var pendingSnapshot: PisaImageEditSnapshot?
    @ObservationIgnored var onStateChanged: (() -> Void)?
    @ObservationIgnored weak var canvasView: PisaImageEditorCanvasUIView? {
        didSet {
            guard let canvasView else { return }
            canvasView.doodleColorHex = doodleColorHex
            canvasView.doodleWidthFraction = doodleWidthFraction
            canvasView.mosaicWidthFraction = mosaicWidthFraction
            canvasView.cropAspectRatio = cropAspectRatio
            canvasView.setToolMode(toolMode)
            canvasView.onStateChanged = { [weak self] canUndo, isEdited in
                guard let self else { return }
                self.canUndo = canUndo
                self.isEdited = isEdited
                self.onStateChanged?()
            }
            if let pendingSnapshot {
                self.pendingSnapshot = nil
                canvasView.bindSnapshot(pendingSnapshot)
            }
        }
    }

    func bindSnapshot(_ snapshot: PisaImageEditSnapshot) {
        if let canvasView {
            pendingSnapshot = nil
            canvasView.bindSnapshot(snapshot)
        } else {
            pendingSnapshot = snapshot
        }
    }

    func exportSnapshot() -> PisaImageEditSnapshot? {
        canvasView?.exportSnapshot()
    }

    @discardableResult
    func undo() -> Bool {
        canvasView?.undo() ?? false
    }

    @discardableResult
    func resetToOriginal() -> Bool {
        canvasView?.resetToOriginal() ?? false
    }

    func resetCropBox() {
        canvasView?.resetCropBox()
    }

    @discardableResult
    func rotateClockwise90() -> Bool {
        canvasView?.rotateClockwise90() ?? false
    }

    @discardableResult
    func applyCurrentCrop() -> Bool {
        canvasView?.applyCurrentCrop() ?? false
    }
}

/// 通用图片编辑 UIKit 画布：涂鸦、马赛克透明遮罩、自由/固定比例裁剪九宫格与 90° 旋转。
final class PisaImageEditorCanvasUIView: UIView {
    private enum UndoStep {
        case strokeAdded
        case baseReplaced(previousImage: CGImage, previousStrokes: [PisaNormalizedStroke], previousHasBaseChanges: Bool)
    }

    var onStateChanged: ((Bool, Bool) -> Void)?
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
    private var initialImage: CGImage?
    private var workingImage: CGImage?
    private var mosaicImage: CGImage?
    private var hasBaseChanges = false

    private var strokes: [PisaNormalizedStroke] = []
    private var undoStack: [UndoStep] = []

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

    var canUndo: Bool { !undoStack.isEmpty }
    var isEdited: Bool { hasBaseChanges || !strokes.isEmpty }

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

    func bindSnapshot(_ snapshot: PisaImageEditSnapshot) {
        initialImage = snapshot.initialImage
        workingImage = snapshot.workingImage
        hasBaseChanges = snapshot.hasBaseChanges
        strokes = snapshot.strokes
        undoStack.removeAll()
        cropRect = PisaImageEditorMath.initialCropRect(imageAspect: currentImageAspect, targetAspect: cropAspectRatio.ratio)
        activePoints.removeAll()
        activeCropHandle = .none
        mosaicImage = PisaImageEditorRenderer.makePixelatedImage(from: snapshot.workingImage)
        computeImageRect()
        setNeedsDisplay()
        notifyStateChanged()
    }

    func exportSnapshot() -> PisaImageEditSnapshot? {
        guard let initImg = initialImage, let workImg = workingImage else { return nil }
        return PisaImageEditSnapshot(
            initialImage: initImg,
            workingImage: workImg,
            strokes: strokes,
            hasBaseChanges: hasBaseChanges
        )
    }

    func undo() -> Bool {
        guard let step = undoStack.popLast() else { return false }
        switch step {
        case .strokeAdded:
            if !strokes.isEmpty { strokes.removeLast() }
        case .baseReplaced(let prevImg, let prevStrokes, let prevChanged):
            workingImage = prevImg
            strokes = prevStrokes
            hasBaseChanges = prevChanged
            mosaicImage = PisaImageEditorRenderer.makePixelatedImage(from: prevImg)
            computeImageRect()
        }
        cropRect = PisaImageEditorMath.initialCropRect(imageAspect: currentImageAspect, targetAspect: cropAspectRatio.ratio)
        setNeedsDisplay()
        notifyStateChanged()
        return true
    }

    func resetToOriginal() -> Bool {
        guard let initImg = initialImage, isEdited || !undoStack.isEmpty else { return false }
        workingImage = initImg
        hasBaseChanges = false
        strokes.removeAll()
        undoStack.removeAll()
        cropRect = PisaImageEditorMath.initialCropRect(imageAspect: currentImageAspect, targetAspect: cropAspectRatio.ratio)
        mosaicImage = PisaImageEditorRenderer.makePixelatedImage(from: initImg)
        computeImageRect()
        setNeedsDisplay()
        notifyStateChanged()
        return true
    }

    func resetCropBox() {
        cropRect = PisaImageEditorMath.initialCropRect(imageAspect: currentImageAspect, targetAspect: cropAspectRatio.ratio)
        setNeedsDisplay()
    }

    func rotateClockwise90() -> Bool {
        guard let base = workingImage,
              let baked = PisaImageEditorRenderer.renderComposite(base: base, strokes: strokes),
              let rotated = PisaImageEditorRenderer.rotateClockwise90(baked) else {
            return false
        }
        pushBaseReplacement(rotated)
        return true
    }

    func applyCurrentCrop() -> Bool {
        guard let base = workingImage, !cropRect.isFull,
              let baked = PisaImageEditorRenderer.renderComposite(base: base, strokes: strokes),
              let cropped = PisaImageEditorRenderer.crop(baked, rect: cropRect) else {
            return false
        }
        pushBaseReplacement(cropped)
        return true
    }

    private static let maxUndoSteps = 20

    private func pushUndoStep(_ step: UndoStep) {
        undoStack.append(step)
        if undoStack.count > Self.maxUndoSteps {
            undoStack.removeFirst()
        }
    }

    private func pushBaseReplacement(_ newBase: CGImage) {
        guard let prevBase = workingImage else { return }
        pushUndoStep(.baseReplaced(previousImage: prevBase, previousStrokes: strokes, previousHasBaseChanges: hasBaseChanges))
        workingImage = newBase
        strokes.removeAll()
        hasBaseChanges = true
        cropRect = PisaImageEditorMath.initialCropRect(imageAspect: currentImageAspect, targetAspect: cropAspectRatio.ratio)
        mosaicImage = PisaImageEditorRenderer.makePixelatedImage(from: newBase)
        computeImageRect()
        setNeedsDisplay()
        notifyStateChanged()
    }

    private func notifyStateChanged() {
        onStateChanged?(canUndo, isEdited)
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

        // 2. 马赛克透明层
        let activeMosaic = toolMode == .mosaic && !activePoints.isEmpty
        let mosaicStrokes = strokes.filter(\.isMosaic)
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
        ctx.saveGState()
        ctx.setLineCap(.round)
        ctx.setLineJoin(.round)
        for stroke in strokes where !stroke.isMosaic {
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
            strokes.append(
                PisaNormalizedStroke(
                    isMosaic: isMosaic,
                    colorHex: isMosaic ? 0xFFFFFF : doodleColorHex,
                    widthFraction: isMosaic ? mosaicWidthFraction : doodleWidthFraction,
                    points: activePoints
                )
            )
            pushUndoStep(.strokeAdded)
            activePoints.removeAll()
            setNeedsDisplay()
            notifyStateChanged()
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
}

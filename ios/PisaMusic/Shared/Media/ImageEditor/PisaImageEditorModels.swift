import Foundation
import CoreGraphics

/// 编辑器工具模式（对齐 Android `PmEditorToolMode`）。
nonisolated enum PisaImageEditorTool: Hashable, Sendable {
    case none
    case doodle
    case mosaic
    case crop
}

/// 裁剪比例预设：自由裁剪或锁定固定宽高比（如 1:1 头像/封面）。
nonisolated enum PisaCropAspectRatio: Hashable, Sendable {
    case free
    case square
    case fixed(width: CGFloat, height: CGFloat)

    var ratio: CGFloat? {
        switch self {
        case .free: return nil
        case .square: return 1.0
        case .fixed(let width, let height):
            if width.isFinite, height.isFinite, width > 0, height > 0 {
                let value = width / height
                return value.isFinite && value > 0 ? value : nil
            }
            return nil
        }
    }
}

nonisolated struct PisaNormalizedPoint: Hashable, Sendable {
    let x: CGFloat
    let y: CGFloat
}

nonisolated struct PisaNormalizedStroke: Hashable, Sendable {
    let isMosaic: Bool
    /// RGBA Hex（例如 `0xFF3B30`），马赛克笔画忽略。
    let colorHex: UInt32
    /// 相对于图像短边的线宽比例。
    let widthFraction: CGFloat
    let points: [PisaNormalizedPoint]
}

nonisolated struct PisaNormalizedCropRect: Hashable, Sendable {
    var left: CGFloat = 0
    var top: CGFloat = 0
    var right: CGFloat = 1
    var bottom: CGFloat = 1

    var width: CGFloat { max(0, right - left) }
    var height: CGFloat { max(0, bottom - top) }
    var isFull: Bool {
        left <= 0.002 && top <= 0.002 && right >= 0.998 && bottom >= 0.998
    }
}

nonisolated enum PisaCropDragHandle: Hashable, Sendable {
    case none
    case topLeft, topRight, bottomLeft, bottomRight
    case left, top, right, bottom
    case move
}

/// 涂鸦 7 色色板与 3 档马赛克线宽常量（对齐 Android `PmImageEditorActivity`）。
nonisolated enum PisaImageEditorPalette {
    static let doodleColors: [UInt32] = [
        0xFFFFFF, // 白
        0x181B22, // 黑
        0xFF3B30, // 红（默认）
        0xFFCC00, // 黄
        0x34C759, // 绿
        0x007AFF, // 蓝
        0xAF52DE  // 紫
    ]

    static let defaultDoodleColorIndex = 2
    static let defaultDoodleWidthFraction: CGFloat = 0.014
    /// 0=小, 1=中, 2=大
    static let mosaicWidthFractions: [CGFloat] = [0.032, 0.055, 0.088]
    static let defaultMosaicLevel = 1
}

/// 纯几何裁剪约束与像素映射计算（对齐 Android `PmImageEditorMath` 并支持固定比例锁定）。
nonisolated enum PisaImageEditorMath {
    static let minCropFraction: CGFloat = 0.12

    static func clamp(_ value: CGFloat, min minValue: CGFloat, max maxValue: CGFloat) -> CGFloat {
        Swift.min(Swift.max(value, minValue), maxValue)
    }

    static func initialCropRect(imageAspect: CGFloat, targetAspect: CGFloat?) -> PisaNormalizedCropRect {
        guard let targetAspect, targetAspect.isFinite, targetAspect > 0,
              imageAspect.isFinite, imageAspect > 0 else {
            return PisaNormalizedCropRect()
        }
        // normRatio = (cropW / cropH) = targetAspect / imageAspect
        let normRatio = targetAspect / imageAspect
        guard normRatio.isFinite, normRatio > 0 else { return PisaNormalizedCropRect() }
        let w: CGFloat
        let h: CGFloat
        if normRatio >= 1 {
            w = 1
            h = 1 / normRatio
        } else {
            h = 1
            w = normRatio
        }
        let left = (1 - w) * 0.5
        let top = (1 - h) * 0.5
        return PisaNormalizedCropRect(left: left, top: top, right: left + w, bottom: top + h)
    }

    static func clampCropRect(_ rect: PisaNormalizedCropRect) -> PisaNormalizedCropRect {
        let l = clamp(rect.left, min: 0, max: 1 - minCropFraction)
        let t = clamp(rect.top, min: 0, max: 1 - minCropFraction)
        let r = clamp(rect.right, min: l + minCropFraction, max: 1)
        let b = clamp(rect.bottom, min: t + minCropFraction, max: 1)
        return PisaNormalizedCropRect(left: l, top: t, right: r, bottom: b)
    }

    static func adjustCropRect(
        start: PisaNormalizedCropRect,
        handle: PisaCropDragHandle,
        dxNorm: CGFloat,
        dyNorm: CGFloat,
        imageAspect: CGFloat = 1,
        lockedAspect: CGFloat? = nil
    ) -> PisaNormalizedCropRect {
        if handle == .none { return start }

        if handle == .move {
            let w = min(1, start.width)
            let h = min(1, start.height)
            let newLeft = clamp(start.left + dxNorm, min: 0, max: 1 - w)
            let newTop = clamp(start.top + dyNorm, min: 0, max: 1 - h)
            return PisaNormalizedCropRect(left: newLeft, top: newTop, right: newLeft + w, bottom: newTop + h)
        }

        if let lockedAspect, lockedAspect.isFinite, lockedAspect > 0, imageAspect.isFinite, imageAspect > 0,
           (lockedAspect / imageAspect).isFinite, lockedAspect / imageAspect > 0 {
            return adjustLockedCropRect(
                start: start,
                handle: handle,
                dxNorm: dxNorm,
                dyNorm: dyNorm,
                normRatio: lockedAspect / imageAspect
            )
        }

        var next = start
        switch handle {
        case .left:
            next.left = clamp(start.left + dxNorm, min: 0, max: start.right - minCropFraction)
        case .right:
            next.right = clamp(start.right + dxNorm, min: start.left + minCropFraction, max: 1)
        case .top:
            next.top = clamp(start.top + dyNorm, min: 0, max: start.bottom - minCropFraction)
        case .bottom:
            next.bottom = clamp(start.bottom + dyNorm, min: start.top + minCropFraction, max: 1)
        case .topLeft:
            next.left = clamp(start.left + dxNorm, min: 0, max: start.right - minCropFraction)
            next.top = clamp(start.top + dyNorm, min: 0, max: start.bottom - minCropFraction)
        case .topRight:
            next.right = clamp(start.right + dxNorm, min: start.left + minCropFraction, max: 1)
            next.top = clamp(start.top + dyNorm, min: 0, max: start.bottom - minCropFraction)
        case .bottomLeft:
            next.left = clamp(start.left + dxNorm, min: 0, max: start.right - minCropFraction)
            next.bottom = clamp(start.bottom + dyNorm, min: start.top + minCropFraction, max: 1)
        case .bottomRight:
            next.right = clamp(start.right + dxNorm, min: start.left + minCropFraction, max: 1)
            next.bottom = clamp(start.bottom + dyNorm, min: start.top + minCropFraction, max: 1)
        case .none, .move:
            break
        }
        return next
    }

    private static func adjustLockedCropRect(
        start: PisaNormalizedCropRect,
        handle: PisaCropDragHandle,
        dxNorm: CGFloat,
        dyNorm: CGFloat,
        normRatio: CGFloat
    ) -> PisaNormalizedCropRect {
        let minW = minCropFraction * min(1, normRatio)
        let minH = minCropFraction * min(1, 1 / normRatio)

        switch handle {
        case .topLeft, .topRight, .bottomLeft, .bottomRight:
            let anchorX = (handle == .topLeft || handle == .bottomLeft) ? start.right : start.left
            let anchorY = (handle == .topLeft || handle == .topRight) ? start.bottom : start.top
            let signX: CGFloat = (handle == .topLeft || handle == .bottomLeft) ? -1 : 1
            let signY: CGFloat = (handle == .topLeft || handle == .topRight) ? -1 : 1

            let maxWByX = signX < 0 ? anchorX : (1 - anchorX)
            let maxHByY = signY < 0 ? anchorY : (1 - anchorY)
            let maxW = min(maxWByX, maxHByY * normRatio)
            let safeMinW = min(minW, maxW)

            let candidateW = start.width + signX * dxNorm
            let candidateWFromY = (start.height + signY * dyNorm) * normRatio
            let rawW = abs(dxNorm) >= abs(dyNorm) ? candidateW : candidateWFromY
            let w = clamp(rawW, min: safeMinW, max: maxW)
            let h = w / normRatio

            let l = signX < 0 ? anchorX - w : anchorX
            let r = signX < 0 ? anchorX : anchorX + w
            let t = signY < 0 ? anchorY - h : anchorY
            let b = signY < 0 ? anchorY : anchorY + h
            return PisaNormalizedCropRect(left: l, top: t, right: r, bottom: b)

        case .left, .right:
            let anchorX = handle == .left ? start.right : start.left
            let signX: CGFloat = handle == .left ? -1 : 1
            let centerY = (start.top + start.bottom) * 0.5
            let maxH = min(centerY * 2, (1 - centerY) * 2)
            let maxWByX = signX < 0 ? anchorX : (1 - anchorX)
            let maxW = min(maxWByX, maxH * normRatio)
            let safeMinW = min(minW, maxW)
            let w = clamp(start.width + signX * dxNorm, min: safeMinW, max: maxW)
            let h = w / normRatio
            return PisaNormalizedCropRect(
                left: signX < 0 ? anchorX - w : anchorX,
                top: centerY - h * 0.5,
                right: signX < 0 ? anchorX : anchorX + w,
                bottom: centerY + h * 0.5
            )

        case .top, .bottom:
            let anchorY = handle == .top ? start.bottom : start.top
            let signY: CGFloat = handle == .top ? -1 : 1
            let centerX = (start.left + start.right) * 0.5
            let maxW = min(centerX * 2, (1 - centerX) * 2)
            let maxHByY = signY < 0 ? anchorY : (1 - anchorY)
            let maxH = min(maxHByY, maxW / normRatio)
            let safeMinH = min(minH, maxH)
            let h = clamp(start.height + signY * dyNorm, min: safeMinH, max: maxH)
            let w = h * normRatio
            return PisaNormalizedCropRect(
                left: centerX - w * 0.5,
                top: signY < 0 ? anchorY - h : anchorY,
                right: centerX + w * 0.5,
                bottom: signY < 0 ? anchorY : anchorY + h
            )

        case .none, .move:
            return start
        }
    }

    static func toPixelCropBounds(rect: PisaNormalizedCropRect, pixelWidth: Int, pixelHeight: Int,
                                  lockedAspect: CGFloat? = nil) -> CGRect {
        let w = max(1, pixelWidth)
        let h = max(1, pixelHeight)
        let l = clamp(rect.left, min: 0, max: 1)
        let t = clamp(rect.top, min: 0, max: 1)
        let r = clamp(rect.right, min: l, max: 1)
        let b = clamp(rect.bottom, min: t, max: 1)
        let left = min(max(0, Int(l * CGFloat(w))), w - 1)
        let top = min(max(0, Int(t * CGFloat(h))), h - 1)
        let right = min(max(left + 1, Int(r * CGFloat(w))), w)
        let bottom = min(max(top + 1, Int(b * CGFloat(h))), h)
        let cropWidth = right - left
        let cropHeight = bottom - top
        guard let lockedAspect, lockedAspect.isFinite, lockedAspect > 0 else {
            return CGRect(x: left, y: top, width: cropWidth, height: cropHeight)
        }
        var finalWidth = cropWidth
        var finalHeight = cropHeight
        if CGFloat(cropWidth) / CGFloat(cropHeight) > lockedAspect {
            finalWidth = max(1, min(cropWidth, Int((CGFloat(cropHeight) * lockedAspect).rounded())))
        } else {
            finalHeight = max(1, min(cropHeight, Int((CGFloat(cropWidth) / lockedAspect).rounded())))
        }
        return CGRect(x: left + (cropWidth - finalWidth) / 2, y: top + (cropHeight - finalHeight) / 2,
                      width: finalWidth, height: finalHeight)
    }
}

/// 编辑历史仅保存矢量笔画与几何操作，换图与撤销不保留每一步的大位图。
nonisolated enum PisaImageEditOperation: Hashable, Sendable {
    case stroke(PisaNormalizedStroke)
    case rotateClockwise90
    case crop(PisaNormalizedCropRect, aspect: CGFloat?)
}

nonisolated struct PisaImageEditHistory: Sendable {
    private(set) var operations: [PisaImageEditOperation] = []
    private(set) var revision = UUID()
    private(set) var sourceFingerprint: Data?
    private var undoFloor = 0
    private static let maxUndoSteps = 20

    var canUndo: Bool { operations.count > undoFloor }
    var isEdited: Bool { !operations.isEmpty }

    mutating func bindSource(_ fingerprint: Data) throws {
        if let sourceFingerprint, sourceFingerprint != fingerprint { throw APIError.imageInvalid }
        sourceFingerprint = fingerprint
    }

    mutating func resetEdits() {
        operations.removeAll()
        undoFloor = 0
        revision = UUID()
    }

    mutating func append(_ operation: PisaImageEditOperation) {
        operations.append(operation)
        undoFloor = max(undoFloor, operations.count - Self.maxUndoSteps)
        revision = UUID()
    }

    @discardableResult
    mutating func undo() -> PisaImageEditOperation? {
        guard canUndo else { return nil }
        revision = UUID()
        return operations.removeLast()
    }
}

/// 当前画布仅保留原工作图及正在编辑的图像。
nonisolated struct PisaImageEditSnapshot: Sendable {
    let initialImage: CGImage
    var workingImage: CGImage
    var mosaicImage: CGImage
    var strokes: [PisaNormalizedStroke]
    var history: PisaImageEditHistory

    var isEdited: Bool { history.isEdited }
}

nonisolated struct PisaImageStrokeLayers: Sendable {
    let mosaic: CGImage?
    let doodle: CGImage?
}

/// 编辑器启动请求（支持单图/多图、自由或固定裁剪比例、工具开关与可选原图开关）。
nonisolated struct PisaImageEditorRequest: Identifiable, Sendable {
    let id: UUID
    let sources: [URL]
    var initialIndex: Int
    var cropAspectRatio: PisaCropAspectRatio
    var initialTool: PisaImageEditorTool
    var allowOriginalToggle: Bool
    var initialSendOriginal: Bool
    var confirmButtonText: String
    var enableCrop: Bool
    var enableDoodle: Bool
    var enableMosaic: Bool
    var validateUploadLimits: Bool

    init(
        sources: [URL],
        initialIndex: Int = 0,
        cropAspectRatio: PisaCropAspectRatio = .free,
        initialTool: PisaImageEditorTool = .none,
        allowOriginalToggle: Bool = false,
        initialSendOriginal: Bool = false,
        confirmButtonText: String = "完成",
        enableCrop: Bool = true,
        enableDoodle: Bool = true,
        enableMosaic: Bool = true,
        validateUploadLimits: Bool = false
    ) {
        self.id = UUID()
        self.sources = sources
        self.initialIndex = max(0, initialIndex)
        self.cropAspectRatio = cropAspectRatio
        self.initialTool = initialTool
        self.allowOriginalToggle = allowOriginalToggle
        self.initialSendOriginal = initialSendOriginal
        self.confirmButtonText = confirmButtonText.isEmpty ? "完成" : confirmButtonText
        self.enableCrop = enableCrop
        self.enableDoodle = enableDoodle
        self.enableMosaic = enableMosaic
        self.validateUploadLimits = validateUploadLimits
    }
}

nonisolated struct PisaEditedImageItem: Sendable {
    let sourceURL: URL
    let outputURL: URL
    let edited: Bool
    let width: Int
    let height: Int
}

nonisolated struct PisaImageEditorResult: Sendable {
    let items: [PisaEditedImageItem]
    let sendOriginal: Bool
}

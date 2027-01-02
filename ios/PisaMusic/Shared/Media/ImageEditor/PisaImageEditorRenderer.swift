import Foundation
import CoreGraphics
import CryptoKit
import ImageIO
import UniformTypeIdentifiers

/// 通用图片编辑器 CoreGraphics 后台渲染与导出引擎（全 `nonisolated`，零第三方依赖）。
nonisolated enum PisaImageEditorRenderer {
    static let defaultMaxWorkingEdge = 2048

    private static var exportDirectory: URL {
        FileManager.default.temporaryDirectory.appendingPathComponent("pisa_image_editor", isDirectory: true)
    }

    static func decodeWorkingImage(
        from url: URL,
        validateUploadLimits: Bool = false,
        maxLongEdge: Int = defaultMaxWorkingEdge,
        expectedFingerprint: Data? = nil
    ) throws -> CGImage {
        let (source, _) = try imageSource(url, validateUploadLimits: validateUploadLimits, expectedFingerprint: expectedFingerprint)
        return try ImageThumbnailDecoder.thumbnail(source, size: min(defaultMaxWorkingEdge, max(1, maxLongEdge)))
    }

    private static func imageSource(_ url: URL, validateUploadLimits: Bool, expectedFingerprint: Data? = nil,
                                    recordFingerprint: Bool = false) throws -> (ImageThumbnailDecoder.Source, Data?) {
        let data = try UserImageCompression.readBoundedData(from: url)
        let fingerprint = (expectedFingerprint != nil || recordFingerprint) ? Data(SHA256.hash(data: data)) : nil
        if let expectedFingerprint, expectedFingerprint != fingerprint { throw APIError.imageInvalid }
        let source = try validateUploadLimits
            ? UserImageCompression.validatedImageSource(from: data)
            : ImageThumbnailDecoder.validatedSource(data)
        return (source, fingerprint)
    }

    static func restore(from url: URL, history: PisaImageEditHistory, validateUploadLimits: Bool) throws -> PisaImageEditSnapshot {
        let (source, fingerprint) = try imageSource(url, validateUploadLimits: validateUploadLimits,
                                                   expectedFingerprint: history.sourceFingerprint, recordFingerprint: true)
        var boundHistory = history
        if let fingerprint { try boundHistory.bindSource(fingerprint) }
        let base = try ImageThumbnailDecoder.thumbnail(source, size: defaultMaxWorkingEdge)
        return try replay(initial: base, history: boundHistory)
    }

    /// 按原操作顺序重放，裁剪或旋转前将当前笔画层合成到工作图。
    static func replay(initial: CGImage, history: PisaImageEditHistory) throws -> PisaImageEditSnapshot {
        var base = initial
        var strokes: [PisaNormalizedStroke] = []
        for operation in history.operations {
            try Task.checkCancellation()
            switch operation {
            case .stroke(let stroke):
                strokes.append(stroke)
            case .rotateClockwise90, .crop:
                base = try applyGeometry(operation, base: base, strokes: strokes)
                strokes.removeAll()
            }
        }
        guard let mosaic = makePixelatedImage(from: base) else { throw APIError.imageCompression }
        try Task.checkCancellation()
        return .init(initialImage: initial, workingImage: base, mosaicImage: mosaic, strokes: strokes, history: history)
    }

    static func applyGeometry(_ operation: PisaImageEditOperation, base: CGImage, strokes: [PisaNormalizedStroke]) throws -> CGImage {
        let baked = try renderComposite(base: base, strokes: strokes)
        let result: CGImage?
        switch operation {
        case .rotateClockwise90: result = rotateClockwise90(baked)
        case .crop(let rect, let aspect): result = crop(baked, rect: rect, aspect: aspect)
        case .stroke: throw APIError.invalidRequest
        }
        guard let result else { throw APIError.imageCompression }
        try Task.checkCancellation()
        return result
    }

    /// 短边约 26 格像素化马赛克底图（与 Android `createPixelatedBitmap` 一致）。
    static func makePixelatedImage(from source: CGImage) -> CGImage? {
        let shortSide = CGFloat(max(1, min(source.width, source.height)))
        let factor = max(6.0, shortSide / 26.0)
        let smallW = max(1, Int(CGFloat(source.width) / factor))
        let smallH = max(1, Int(CGFloat(source.height) / factor))
        let colorSpace = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
        guard let ctx = CGContext(
            data: nil,
            width: smallW,
            height: smallH,
            bitsPerComponent: 8,
            bytesPerRow: 0,
            space: colorSpace,
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        ) else {
            return nil
        }
        ctx.interpolationQuality = .none
        ctx.draw(source, in: CGRect(x: 0, y: 0, width: smallW, height: smallH))
        return ctx.makeImage()
    }

    /// 合成底图与编辑层。马赛克图生成失败时中止，确保打码不会被跳过。
    static func renderComposite(base: CGImage, strokes: [PisaNormalizedStroke]) throws -> CGImage {
        try Task.checkCancellation()
        guard !strokes.isEmpty else { return base }
        let rect = CGRect(x: 0, y: 0, width: base.width, height: base.height)
        let ctx = try makeContext(width: base.width, height: base.height)
        ctx.draw(base, in: rect)
        let mosaicStrokes = strokes.filter(\.isMosaic)
        if !mosaicStrokes.isEmpty {
            guard let mosaic = makePixelatedImage(from: base) else { throw APIError.imageCompression }
            try drawLayer(mosaicStrokes, mosaic: mosaic, in: ctx, rect: rect)
        }
        try drawLayer(strokes.filter { !$0.isMosaic }, mosaic: nil, in: ctx, rect: rect)
        guard let rendered = ctx.makeImage() else { throw APIError.imageCompression }
        try Task.checkCancellation()
        return rendered
    }

    /// 为画布缓存已完成笔画的透明层；触摸过程中仅绘制尚未缓存的笔画。
    static func previewLayers(width: Int, height: Int, strokes: [PisaNormalizedStroke], mosaic: CGImage) throws -> PisaImageStrokeLayers {
        let scale = min(1, 1536 / CGFloat(max(width, height)))
        let w = max(1, Int(CGFloat(width) * scale))
        let h = max(1, Int(CGFloat(height) * scale))
        let rect = CGRect(x: 0, y: 0, width: w, height: h)

        func layer(_ strokes: [PisaNormalizedStroke], mosaic: CGImage?) throws -> CGImage? {
            guard !strokes.isEmpty else { return nil }
            let ctx = try makeContext(width: w, height: h)
            try drawLayer(strokes, mosaic: mosaic, in: ctx, rect: rect)
            guard let image = ctx.makeImage() else { throw APIError.imageCompression }
            return image
        }

        return .init(mosaic: try layer(strokes.filter(\.isMosaic), mosaic: mosaic),
                     doodle: try layer(strokes.filter { !$0.isMosaic }, mosaic: nil))
    }

    private static func makeContext(width: Int, height: Int) throws -> CGContext {
        guard let ctx = CGContext(data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0,
                                  space: CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB(),
                                  bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else {
            throw APIError.imageCompression
        }
        return ctx
    }

    private static func drawLayer(_ strokes: [PisaNormalizedStroke], mosaic: CGImage?, in ctx: CGContext, rect: CGRect) throws {
        guard !strokes.isEmpty else { return }
        ctx.saveGState()
        if mosaic != nil { ctx.beginTransparencyLayer(in: rect, auxiliaryInfo: nil) }
        defer {
            if mosaic != nil { ctx.endTransparencyLayer() }
            ctx.restoreGState()
        }
        ctx.saveGState()
        do {
            defer { ctx.restoreGState() }
            ctx.translateBy(x: 0, y: rect.height)
            ctx.scaleBy(x: 1, y: -1)
            ctx.setLineCap(.round)
            ctx.setLineJoin(.round)
            for stroke in strokes {
                try Task.checkCancellation()
                let color = mosaic != nil ? UInt32(0xFFFFFF) : stroke.colorHex
                let r = CGFloat((color >> 16) & 0xFF) / 255
                let g = CGFloat((color >> 8) & 0xFF) / 255
                let b = CGFloat(color & 0xFF) / 255
                ctx.setStrokeColor(red: r, green: g, blue: b, alpha: 1)
                ctx.setFillColor(red: r, green: g, blue: b, alpha: 1)
                drawNormalizedStroke(stroke, in: ctx, width: rect.width, height: rect.height, shortSide: min(rect.width, rect.height))
            }
        }
        if let mosaic {
            ctx.setBlendMode(.sourceIn)
            ctx.interpolationQuality = .none
            ctx.draw(mosaic, in: rect)
        }
    }

    static func drawNormalizedStroke(
        _ stroke: PisaNormalizedStroke,
        in ctx: CGContext,
        origin: CGPoint = .zero,
        width: CGFloat,
        height: CGFloat,
        shortSide: CGFloat
    ) {
        let pts = stroke.points
        guard !pts.isEmpty else { return }
        let lineWidth = max(2.0, stroke.widthFraction * shortSide)
        if pts.count == 1 {
            let x = origin.x + pts[0].x * width
            let y = origin.y + pts[0].y * height
            let r = lineWidth * 0.5
            ctx.fillEllipse(in: CGRect(x: x - r, y: y - r, width: lineWidth, height: lineWidth))
            return
        }
        ctx.setLineWidth(lineWidth)
        ctx.beginPath()
        var px = origin.x + pts[0].x * width
        var py = origin.y + pts[0].y * height
        ctx.move(to: CGPoint(x: px, y: py))
        for index in 1..<pts.count {
            let cx = origin.x + pts[index].x * width
            let cy = origin.y + pts[index].y * height
            let midX = (px + cx) * 0.5
            let midY = (py + cy) * 0.5
            ctx.addQuadCurve(to: CGPoint(x: midX, y: midY), control: CGPoint(x: px, y: py))
            px = cx
            py = cy
        }
        ctx.addLine(to: CGPoint(x: px, y: py))
        ctx.strokePath()
    }

    static func rotateClockwise90(_ image: CGImage) -> CGImage? {
        let w = image.width
        let h = image.height
        let newW = h
        let newH = w
        let colorSpace = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
        guard let ctx = CGContext(
            data: nil,
            width: newW,
            height: newH,
            bitsPerComponent: 8,
            bytesPerRow: 0,
            space: colorSpace,
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        ) else {
            return nil
        }
        ctx.translateBy(x: 0, y: CGFloat(newH))
        ctx.rotate(by: -.pi / 2)
        ctx.draw(image, in: CGRect(x: 0, y: 0, width: w, height: h))
        return ctx.makeImage()
    }

    static func crop(_ image: CGImage, rect: PisaNormalizedCropRect, aspect: CGFloat? = nil) -> CGImage? {
        let bounds = PisaImageEditorMath.toPixelCropBounds(rect: rect, pixelWidth: image.width, pixelHeight: image.height, lockedAspect: aspect)
        return image.cropping(to: bounds)
    }

    /// 导出编辑成品至临时目录（不覆盖原文件）：透明图 PNG，不透明图 JPEG 0.92。
    static func exportImage(_ image: CGImage) throws -> URL {
        try Task.checkCancellation()
        let fm = FileManager.default
        try fm.createDirectory(at: exportDirectory, withIntermediateDirectories: true)

        let alpha = hasAlpha(image)
        let format: UTType = alpha ? .png : .jpeg
        let ext = alpha ? "png" : "jpg"
        let shortID = UUID().uuidString.replacingOccurrences(of: "-", with: "").lowercased().prefix(12)
        let url = exportDirectory.appendingPathComponent("edited_\(shortID).\(ext)")

        let buffer = NSMutableData()
        guard let destination = CGImageDestinationCreateWithData(buffer, format.identifier as CFString, 1, nil) else {
            throw APIError.imageCompression
        }
        let props: [CFString: Any] = alpha ? [:] : [kCGImageDestinationLossyCompressionQuality: 0.92]
        CGImageDestinationAddImage(destination, image, props as CFDictionary)
        guard CGImageDestinationFinalize(destination), buffer.length > 0 else {
            throw APIError.imageCompression
        }
        try Task.checkCancellation()
        try (buffer as Data).write(to: url, options: .atomic)
        return url
    }

    /// 全批校验并导出，一项失败或取消即清理已生成的临时成品。
    @concurrent static func exportBatch(sources: [URL], histories: [Int: PisaImageEditHistory],
                                        validateUploadLimits: Bool) async throws -> [PisaEditedImageItem] {
        var results: [PisaEditedImageItem] = []
        results.reserveCapacity(sources.count)
        do {
            for (index, url) in sources.enumerated() {
                try Task.checkCancellation()
                if let history = histories[index], history.isEdited {
                    let snapshot = try restore(from: url, history: history, validateUploadLimits: validateUploadLimits)
                    let composite = try renderComposite(base: snapshot.workingImage, strokes: snapshot.strokes)
                    let output = try exportImage(composite)
                    results.append(.init(sourceURL: url, outputURL: output, edited: true, width: composite.width, height: composite.height))
                } else {
                    let (source, _) = try imageSource(url, validateUploadLimits: validateUploadLimits,
                                                       expectedFingerprint: histories[index]?.sourceFingerprint)
                    _ = try ImageThumbnailDecoder.thumbnail(source, size: 64)
                    results.append(.init(sourceURL: url, outputURL: url, edited: false,
                                         width: source.orientedWidth, height: source.orientedHeight))
                }
            }
            try Task.checkCancellation()
            return results
        } catch {
            discardExports(results)
            throw error
        }
    }

    @concurrent static func discardCancelledExports(_ items: [PisaEditedImageItem]) async {
        discardExports(items)
    }

    private static func discardExports(_ items: [PisaEditedImageItem]) {
        for item in items where item.edited { try? FileManager.default.removeItem(at: item.outputURL) }
    }

    static func cleanupTemporaryExports(olderThan maxAge: TimeInterval = 24 * 3600) {
        let fm = FileManager.default
        guard let files = try? fm.contentsOfDirectory(
            at: exportDirectory,
            includingPropertiesForKeys: [.contentModificationDateKey],
            options: [.skipsHiddenFiles]
        ) else { return }
        let cutoff = Date().addingTimeInterval(-maxAge)
        for file in files {
            guard !Task.isCancelled else { return }
            let modified = (try? file.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast
            if modified < cutoff {
                try? fm.removeItem(at: file)
            }
        }
    }

    private static func hasAlpha(_ image: CGImage) -> Bool {
        switch image.alphaInfo {
        case .first, .last, .premultipliedFirst, .premultipliedLast, .alphaOnly:
            true
        default:
            false
        }
    }
}

/// 缩略图在共用后台队列逐张解码，窗口展示多张图片时也保持有界并发。
actor PisaImageEditorThumbnailWorker {
    static let shared = PisaImageEditorThumbnailWorker()

    func thumbnail(url: URL, history: PisaImageEditHistory?, validateUploadLimits: Bool) throws -> CGImage {
        try Task.checkCancellation()
        let base = try PisaImageEditorRenderer.decodeWorkingImage(from: url, validateUploadLimits: validateUploadLimits,
                                                                  maxLongEdge: 256, expectedFingerprint: history?.sourceFingerprint)
        guard let history, history.isEdited else { return base }
        let edited = try PisaImageEditorRenderer.replay(initial: base, history: history)
        return try PisaImageEditorRenderer.renderComposite(base: edited.workingImage, strokes: edited.strokes)
    }
}

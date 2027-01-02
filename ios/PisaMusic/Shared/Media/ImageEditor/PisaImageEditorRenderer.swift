import Foundation
import CoreGraphics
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
        maxLongEdge: Int = defaultMaxWorkingEdge
    ) throws -> CGImage {
        let data = try UserImageCompression.readBoundedData(from: url)
        let source: CGImageSource
        let width: Int
        let height: Int
        if validateUploadLimits {
            (source, width, height) = try UserImageCompression.validatedImageSource(from: data)
        } else {
            guard let created = CGImageSourceCreateWithData(data as CFData, [kCGImageSourceShouldCache: false] as CFDictionary),
                  let props = CGImageSourceCopyPropertiesAtIndex(created, 0, nil) as? [CFString: Any],
                  let w = props[kCGImagePropertyPixelWidth] as? Int,
                  let h = props[kCGImagePropertyPixelHeight] as? Int,
                  w > 0, h > 0 else {
                throw APIError.imageInvalid
            }
            source = created
            width = w
            height = h
        }

        let targetMax = min(max(width, height), max(256, maxLongEdge))
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceThumbnailMaxPixelSize: targetMax,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true
        ]
        guard let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else {
            throw APIError.imageInvalid
        }
        return image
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

    /// 合成工作底图、马赛克笔画层与涂鸦笔画层。
    static func renderComposite(base: CGImage, strokes: [PisaNormalizedStroke]) -> CGImage? {
        if strokes.isEmpty { return base }
        let width = base.width
        let height = base.height
        let colorSpace = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
        guard let ctx = CGContext(
            data: nil,
            width: width,
            height: height,
            bitsPerComponent: 8,
            bytesPerRow: 0,
            space: colorSpace,
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        ) else {
            return nil
        }

        let w = CGFloat(width)
        let h = CGFloat(height)
        let shortSide = min(w, h)
        let fullRect = CGRect(x: 0, y: 0, width: w, height: h)

        // 1. 底层工作图（CG 默认左下原点）
        ctx.draw(base, in: fullRect)

        // 2. 马赛克透明层（笔画坐标系翻转至左上原点，绘制后以 `.sourceIn` 合成像素方块图）
        let mosaicStrokes = strokes.filter(\.isMosaic)
        if !mosaicStrokes.isEmpty, let mosaic = makePixelatedImage(from: base) {
            ctx.saveGState()
            ctx.beginTransparencyLayer(in: fullRect, auxiliaryInfo: nil)
            ctx.saveGState()
            ctx.translateBy(x: 0, y: h)
            ctx.scaleBy(x: 1, y: -1)
            ctx.setStrokeColor(red: 1, green: 1, blue: 1, alpha: 1)
            ctx.setFillColor(red: 1, green: 1, blue: 1, alpha: 1)
            ctx.setLineCap(.round)
            ctx.setLineJoin(.round)
            for stroke in mosaicStrokes {
                drawNormalizedStroke(stroke, in: ctx, width: w, height: h, shortSide: shortSide)
            }
            ctx.restoreGState()

            ctx.setBlendMode(.sourceIn)
            ctx.interpolationQuality = .none
            ctx.draw(mosaic, in: fullRect)
            ctx.endTransparencyLayer()
            ctx.restoreGState()
        }

        // 3. 涂鸦层（左上原点平滑贝塞尔路径）
        let doodleStrokes = strokes.filter { !$0.isMosaic }
        if !doodleStrokes.isEmpty {
            ctx.saveGState()
            ctx.translateBy(x: 0, y: h)
            ctx.scaleBy(x: 1, y: -1)
            ctx.setLineCap(.round)
            ctx.setLineJoin(.round)
            for stroke in doodleStrokes {
                let r = CGFloat((stroke.colorHex >> 16) & 0xFF) / 255.0
                let g = CGFloat((stroke.colorHex >> 8) & 0xFF) / 255.0
                let b = CGFloat(stroke.colorHex & 0xFF) / 255.0
                ctx.setStrokeColor(red: r, green: g, blue: b, alpha: 1)
                ctx.setFillColor(red: r, green: g, blue: b, alpha: 1)
                drawNormalizedStroke(stroke, in: ctx, width: w, height: h, shortSide: shortSide)
            }
            ctx.restoreGState()
        }

        return ctx.makeImage()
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

    static func crop(_ image: CGImage, rect: PisaNormalizedCropRect) -> CGImage? {
        let bounds = PisaImageEditorMath.toPixelCropBounds(rect: rect, pixelWidth: image.width, pixelHeight: image.height)
        return image.cropping(to: bounds)
    }

    /// 导出编辑成品至临时目录（不覆盖原文件）：透明图 PNG，不透明图 JPEG 0.92。
    static func exportImage(_ image: CGImage) throws -> URL {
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
        try (buffer as Data).write(to: url, options: .atomic)
        return url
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

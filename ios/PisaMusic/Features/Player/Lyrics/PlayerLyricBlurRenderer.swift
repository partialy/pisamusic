import CoreImage
import CoreText
import UIKit

/// 串行复用离屏上下文，避免在歌词画布的绘制回调等待模糊位图。
actor PlayerLyricBlurRenderer {
    nonisolated struct Input: Sendable {
        struct Row: Sendable {
            let text: String
            let font: UIFont
            let x: CGFloat
            let baseline: CGFloat
        }

        let key: String
        let size: CGSize
        let scale: CGFloat
        let rows: [Row]
    }

    static let shared = PlayerLyricBlurRenderer()
    private lazy var context = CIContext(options: [.cacheIntermediates: false])
    private let originals = NSCache<NSString, UIImage>()

    private init() { originals.totalCostLimit = 8 * 1024 * 1024 }

    func render(_ input: Input, radius: Double) -> CGImage? {
        guard !Task.isCancelled, let source = sourceImage(input) else { return nil }
        let image = CIImage(cgImage: source)
        let filtered = image.applyingFilter("CIGaussianBlur", parameters: [kCIInputRadiusKey: radius * input.scale])
        return context.createCGImage(filtered, from: image.extent) ?? source
    }

    private func sourceImage(_ input: Input) -> CGImage? {
        let key = "\(input.key)-\(input.scale)" as NSString
        if let cached = originals.object(forKey: key)?.cgImage { return cached }

        let size = input.size
        guard size.width > 0, size.height > 0, size.width * size.height < 2_000_000,
            let bitmap = CGContext(
                data: nil, width: Int(ceil(size.width * input.scale)), height: Int(ceil(size.height * input.scale)),
                bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
        else { return nil }

        // 每个 Core Text 行都在渲染队列内生成，避免和主画布共享排版对象。
        bitmap.translateBy(x: 0, y: Double(bitmap.height) - size.height / 2 * input.scale)
        bitmap.scaleBy(x: input.scale, y: -input.scale)
        bitmap.setFillColor(CGColor(gray: 1, alpha: 1))
        for row in input.rows {
            let text = NSAttributedString(
                string: row.text,
                attributes: [
                    .font: row.font,
                    NSAttributedString.Key(kCTForegroundColorFromContextAttributeName as String): true,
                ])
            let line = CTLineCreateWithAttributedString(text)
            bitmap.saveGState()
            bitmap.translateBy(x: row.x, y: row.baseline)
            bitmap.scaleBy(x: 1, y: -1)
            bitmap.textMatrix = .identity
            bitmap.textPosition = .zero
            CTLineDraw(line, bitmap)
            bitmap.restoreGState()
        }
        guard let source = bitmap.makeImage() else { return nil }
        originals.setObject(UIImage(cgImage: source), forKey: key, cost: source.bytesPerRow * source.height)
        return source
    }
}

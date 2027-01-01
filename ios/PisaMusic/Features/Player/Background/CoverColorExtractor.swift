import SwiftUI
import UIKit

/// 从封面提取的流光配色方案（带防过亮压暗约束，确保白色文字与歌词高可读性）。
struct FlowPalette: Equatable {
    let base: Color
    let baseUIColor: UIColor
    let blobs: [Color]
    let scrimOpacity: Double

    static let fallback = FlowPalette(
        base: Color(red: 0.08, green: 0.09, blue: 0.13),
        baseUIColor: UIColor(red: 0.08, green: 0.09, blue: 0.13, alpha: 1),
        blobs: [
            Color(red: 0.18, green: 0.30, blue: 0.56),
            Color(red: 0.12, green: 0.42, blue: 0.52),
            Color(red: 0.27, green: 0.19, blue: 0.48),
            Color(red: 0.14, green: 0.21, blue: 0.38),
        ],
        scrimOpacity: 0.24
    )
}

/// 封面主色提取与缓存（24×24 离屏降采样 + HSB 饱和度/亮度约束）。
@MainActor
enum CoverColorExtractor {
    private static var cache: [String: FlowPalette] = [:]

    static func palette(for assetName: String) -> FlowPalette {
        if let cached = cache[assetName] {
            return cached
        }
        guard let image = UIImage(named: assetName), let cgImage = image.cgImage else {
            return .fallback
        }
        let extracted = computePalette(from: cgImage)
        cache[assetName] = extracted
        return extracted
    }

    static func palette(for image: UIImage) -> FlowPalette {
        guard let cgImage = image.cgImage else { return .fallback }
        return computePalette(from: cgImage)
    }

    private static func computePalette(from image: CGImage) -> FlowPalette {
        let size = 24
        let bytesPerPixel = 4
        let bytesPerRow = size * bytesPerPixel
        var raw = [UInt8](repeating: 0, count: size * size * bytesPerPixel)

        guard let colorSpace = CGColorSpace(name: CGColorSpace.sRGB),
              let context = CGContext(
                  data: &raw,
                  width: size,
                  height: size,
                  bitsPerComponent: 8,
                  bytesPerRow: bytesPerRow,
                  space: colorSpace,
                  bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
              ) else {
            return .fallback
        }

        context.interpolationQuality = .medium
        context.draw(image, in: CGRect(x: 0, y: 0, width: size, height: size))

        // 按四个象限采样代表色，分别对应流光四光斑，并计算平均亮度。
        let quadrants: [(Range<Int>, Range<Int>)] = [
            (0..<12, 0..<12),
            (12..<24, 0..<12),
            (0..<12, 12..<24),
            (12..<24, 12..<24),
        ]

        var blobUIColors: [UIColor] = []
        var avgR: CGFloat = 0
        var avgG: CGFloat = 0
        var avgB: CGFloat = 0
        var totalSamples: CGFloat = 0

        for (xRange, yRange) in quadrants {
            var rSum: CGFloat = 0
            var gSum: CGFloat = 0
            var bSum: CGFloat = 0
            var count: CGFloat = 0

            for y in yRange {
                for x in xRange {
                    let offset = (y * size + x) * bytesPerPixel
                    let r = CGFloat(raw[offset]) / 255.0
                    let g = CGFloat(raw[offset + 1]) / 255.0
                    let b = CGFloat(raw[offset + 2]) / 255.0
                    rSum += r
                    gSum += g
                    bSum += b
                    avgR += r
                    avgG += g
                    avgB += b
                    count += 1
                    totalSamples += 1
                }
            }

            let rawColor = UIColor(
                red: rSum / max(count, 1),
                green: gSum / max(count, 1),
                blue: bSum / max(count, 1),
                alpha: 1
            )
            blobUIColors.append(tuneBlobColor(rawColor))
        }

        let meanColor = UIColor(
            red: avgR / max(totalSamples, 1),
            green: avgG / max(totalSamples, 1),
            blue: avgB / max(totalSamples, 1),
            alpha: 1
        )
        let baseUIColor = tuneBaseColor(meanColor)
        var meanBrightness: CGFloat = 0
        meanColor.getHue(nil, saturation: nil, brightness: &meanBrightness, alpha: nil)
        let scrimOpacity = Double(min(0.42, max(0.18, 0.16 + meanBrightness * 0.24)))

        return FlowPalette(
            base: Color(uiColor: baseUIColor),
            baseUIColor: baseUIColor,
            blobs: blobUIColors.map { Color(uiColor: $0) },
            scrimOpacity: scrimOpacity
        )
    }

    private static func tuneBlobColor(_ color: UIColor) -> UIColor {
        var h: CGFloat = 0
        var s: CGFloat = 0
        var b: CGFloat = 0
        color.getHue(&h, saturation: &s, brightness: &b, alpha: nil)
        let tunedS = min(0.88, max(0.32, s * 1.28))
        let tunedB = min(0.68, max(0.24, b * 0.92))
        return UIColor(hue: h, saturation: tunedS, brightness: tunedB, alpha: 1)
    }

    private static func tuneBaseColor(_ color: UIColor) -> UIColor {
        var h: CGFloat = 0
        var s: CGFloat = 0
        var b: CGFloat = 0
        color.getHue(&h, saturation: &s, brightness: &b, alpha: nil)
        let tunedS = min(0.62, max(0.22, s * 1.05))
        let tunedB = min(0.28, max(0.10, b * 0.42))
        return UIColor(hue: h, saturation: tunedS, brightness: tunedB, alpha: 1)
    }
}

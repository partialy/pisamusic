import Foundation
import ImageIO

/// 统一按展示尺寸解码图片；私有小图可额外限制原始像素尺寸。
nonisolated enum ImageThumbnailDecoder {
    static func decode(_ data: Data, size: Int, maxSourceDimension: Int? = nil) -> CGImage? {
        guard size > 0,
              let source = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        if let maxSourceDimension {
            guard let info = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
                  let width = info[kCGImagePropertyPixelWidth] as? Int,
                  let height = info[kCGImagePropertyPixelHeight] as? Int,
                  width > 0, height > 0, width <= maxSourceDimension, height <= maxSourceDimension else { return nil }
        }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceThumbnailMaxPixelSize: min(1536, size),
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true
        ]
        return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
    }
}

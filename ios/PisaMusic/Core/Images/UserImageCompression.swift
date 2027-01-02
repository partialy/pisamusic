import Foundation
import ImageIO
import CoreGraphics
import UniformTypeIdentifiers

nonisolated struct CompressedUserImage: Sendable {
    let data: Data
    let fileName: String
    let mimeType: String
}

nonisolated enum UserImageCompression {
    enum Policy: Sendable {
        case avatar, cloudCover
        var maxSide: Int { 1024 }
        var targetBytes: Int { (self == .avatar ? 300 : 500) * 1024 }
    }

    static func compress(_ input: Data, policy: Policy) throws -> CompressedUserImage {
        guard !input.isEmpty, input.count <= 32 * 1024 * 1024,
              let source = CGImageSourceCreateWithData(input as CFData, [kCGImageSourceShouldCache: false] as CFDictionary),
              let identifier = CGImageSourceGetType(source), let type = UTType(identifier as String),
              [.jpeg, .png, .webP, .heic, .heif, .gif, .tiff, .bmp].contains(type),
              let info = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = info[kCGImagePropertyPixelWidth] as? Int, let height = info[kCGImagePropertyPixelHeight] as? Int,
              width > 0, height > 0, width <= 16384, height <= 16384, width * height <= 32_000_000 else {
            throw APIError.imageInvalid
        }
        let supportsWebP = (CGImageDestinationCopyTypeIdentifiers() as? [String])?.contains(UTType.webP.identifier) == true
        let formats: [UTType] = supportsWebP ? [.webP, .jpeg] : [.jpeg]
        for format in formats {
            var side = min(policy.maxSide, max(width, height))
            let minimum = min(side, 64)
            while side >= minimum {
                try Task.checkCancellation()
                let options: [CFString: Any] = [kCGImageSourceCreateThumbnailFromImageAlways: true,
                    kCGImageSourceThumbnailMaxPixelSize: side, kCGImageSourceCreateThumbnailWithTransform: true,
                    kCGImageSourceShouldCacheImmediately: true]
                guard let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else { throw APIError.imageInvalid }
                for quality in [0.85, 0.72, 0.59, 0.46, 0.33] {
                    let bytes = NSMutableData()
                    guard let destination = CGImageDestinationCreateWithData(bytes, format.identifier as CFString, 1, nil) else { break }
                    CGImageDestinationAddImage(destination, image, [kCGImageDestinationLossyCompressionQuality: quality, kCGImageDestinationBackgroundColor: CGColor(gray: 1, alpha: 1)] as CFDictionary)
                    if CGImageDestinationFinalize(destination), bytes.length > 0, bytes.length <= policy.targetBytes {
                        let webp = format == .webP
                        let prefix = policy == .avatar ? "avatar" : "cover"
                        return CompressedUserImage(data: bytes as Data, fileName: "\(prefix)-\(UUID().uuidString.lowercased()).\(webp ? "webp" : "jpg")", mimeType: webp ? "image/webp" : "image/jpeg")
                    }
                }
                if side == minimum { break }
                side = max(minimum, Int(Double(side) * 0.8))
            }
        }
        throw APIError.imageCompression
    }
}

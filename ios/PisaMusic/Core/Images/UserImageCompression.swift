import Foundation
import ImageIO
import CoreGraphics
import UniformTypeIdentifiers

nonisolated struct CompressedUserImage: Sendable {
    let data: Data
    let fileName: String
    let mimeType: String
    let width: Int
    let height: Int

    var byteCount: Int { data.count }
}

/// 统一用户图片压缩器（零第三方依赖，基于系统 ImageIO）。
/// 遵循根规范与 Android `ImageUploadController`：
/// - 原图上限 32 MiB、单边 <= 16384 px、解码像素 <= 3200 万，不覆盖原文件；
/// - 验证真实图像格式，修正 EXIF 方向，等比缩小且不放大，去除附带元数据；
/// - 歌单封面强制 JPEG（仅接受 JPG/PNG/WebP 输入），其余优先 WebP（无编码器自动回退 JPEG）。
nonisolated enum UserImageCompression {
    static let maxSourceBytes = 32 * 1024 * 1024
    static let maxSourceEdge = 16_384
    static let maxSourcePixels = 32_000_000

    private static let readChunkBytes = 64 * 1024
    private static let qualityLadder: [Double] = [0.90, 0.82, 0.74, 0.65, 0.55, 0.44, 0.33]
    private static let allAcceptedInputTypes: Set<UTType> = [.jpeg, .png, .webP, .heic, .heif, .gif, .tiff, .bmp]
    private static let playlistAcceptedInputTypes: Set<UTType> = [.jpeg, .png, .webP]

    enum Policy: Sendable, Hashable {
        case avatar
        case feedback
        case playlistCover
        case cloudCover
        case submissionCover
        case mineBackground
        case playerBackground
        case custom(maxSide: Int, targetBytes: Int, forcesJPEG: Bool, filePrefix: String)

        var maxSide: Int {
            switch self {
            case .avatar, .playlistCover, .cloudCover, .submissionCover: 1024
            case .feedback, .mineBackground: 1920
            case .playerBackground: 2048
            case .custom(let maxSide, _, _, _): max(64, maxSide)
            }
        }

        var targetBytes: Int {
            switch self {
            case .avatar: 300 * 1024
            case .playlistCover, .cloudCover, .submissionCover: 500 * 1024
            case .feedback, .mineBackground: 1024 * 1024
            case .playerBackground: 1536 * 1024
            case .custom(_, let targetBytes, _, _): max(1024, targetBytes)
            }
        }

        var forcesJPEG: Bool {
            switch self {
            case .playlistCover: true
            case .custom(_, _, let forcesJPEG, _): forcesJPEG
            default: false
            }
        }

        var filePrefix: String {
            switch self {
            case .avatar: "avatar"
            case .feedback: "feedback"
            case .playlistCover: "playlist-cover"
            case .cloudCover, .submissionCover: "cover"
            case .mineBackground: "mine-bg"
            case .playerBackground: "player-bg"
            case .custom(_, _, _, let prefix): prefix.isEmpty ? "image" : prefix
            }
        }

        var acceptedInputTypes: Set<UTType> {
            self == .playlistCover ? playlistAcceptedInputTypes : allAcceptedInputTypes
        }
    }

    /// 校验源图尺寸是否在安全解码边界内。
    static func validateSourceDimensions(width: Int, height: Int) throws {
        guard width > 0, height > 0,
              width <= maxSourceEdge, height <= maxSourceEdge,
              Int64(width) * Int64(height) <= Int64(maxSourcePixels) else {
            throw APIError.imageInvalid
        }
    }

    /// 有界分块读取本地文件（不信任外部报告的文件大小），支持取消检测。
    static func readBoundedData(from url: URL, maxBytes: Int = maxSourceBytes) throws -> Data {
        guard url.isFileURL else { throw APIError.imageInvalid }
        do {
            let handle = try FileHandle(forReadingFrom: url)
            defer { try? handle.close() }
            var result = Data()
            while true {
                try Task.checkCancellation()
                let chunk = try handle.read(upToCount: readChunkBytes) ?? Data()
                if chunk.isEmpty { break }
                if result.count + chunk.count > maxBytes {
                    throw APIError.imageInvalid
                }
                result.append(chunk)
            }
            guard !result.isEmpty else { throw APIError.imageInvalid }
            return result
        } catch is CancellationError {
            throw CancellationError()
        } catch let error as APIError {
            throw error
        } catch {
            throw APIError.imageInvalid
        }
    }

    /// 校验真实格式为 GIF 且帧数 > 1（供后续 IM 动图附件策略直接复用）。
    static func isAnimatedGIF(_ input: Data) -> Bool {
        guard !input.isEmpty,
              let source = CGImageSourceCreateWithData(input as CFData, [kCGImageSourceShouldCache: false] as CFDictionary),
              let identifier = CGImageSourceGetType(source),
              UTType(identifier as String) == .gif else {
            return false
        }
        return CGImageSourceGetCount(source) > 1
    }

    /// 读取并验证图像源元数据（真实格式 + 像素边界），返回 `CGImageSource` 与原始像素尺寸。
    static func validatedImageSource(from input: Data, acceptedTypes: Set<UTType> = allAcceptedInputTypes) throws -> (source: CGImageSource, width: Int, height: Int) {
        guard !input.isEmpty, input.count <= maxSourceBytes else {
            throw APIError.imageInvalid
        }
        let sourceOptions: [CFString: Any] = [kCGImageSourceShouldCache: false]
        guard let source = CGImageSourceCreateWithData(input as CFData, sourceOptions as CFDictionary),
              let identifier = CGImageSourceGetType(source),
              let type = UTType(identifier as String),
              acceptedTypes.contains(type),
              let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = properties[kCGImagePropertyPixelWidth] as? Int,
              let height = properties[kCGImagePropertyPixelHeight] as? Int else {
            throw APIError.imageInvalid
        }
        try validateSourceDimensions(width: width, height: height)
        return (source, width, height)
    }

    // MARK: - 同步压缩接口

    static func compress(
        _ input: Data,
        policy: Policy,
        maxBytesOverride: Int? = nil,
        fileBaseName: String? = nil
    ) throws -> CompressedUserImage {
        let budget = maxBytesOverride.map { min(policy.targetBytes, $0) } ?? policy.targetBytes
        guard budget > 0 else { throw APIError.imageInvalid }

        let (source, width, height) = try validatedImageSource(from: input, acceptedTypes: policy.acceptedInputTypes)
        let supportsWebP = (CGImageDestinationCopyTypeIdentifiers() as? [String])?.contains(UTType.webP.identifier) == true
        let formats: [UTType] = policy.forcesJPEG ? [.jpeg] : (supportsWebP ? [.webP, .jpeg] : [.jpeg])
        let baseName = sanitizedBaseName(fileBaseName, defaultPrefix: policy.filePrefix)

        for format in formats {
            var side = min(policy.maxSide, max(width, height))
            let minimum = min(side, 64)
            while side >= minimum {
                try Task.checkCancellation()
                let thumbOptions: [CFString: Any] = [
                    kCGImageSourceCreateThumbnailFromImageAlways: true,
                    kCGImageSourceThumbnailMaxPixelSize: side,
                    kCGImageSourceCreateThumbnailWithTransform: true,
                    kCGImageSourceShouldCacheImmediately: true
                ]
                guard let thumbnail = CGImageSourceCreateThumbnailAtIndex(source, 0, thumbOptions as CFDictionary) else {
                    throw APIError.imageInvalid
                }
                let preparedImage = try normalizeSRGB(thumbnail, flattenWhiteForJPEG: format == .jpeg)
                for quality in qualityLadder {
                    try Task.checkCancellation()
                    let buffer = NSMutableData()
                    guard let destination = CGImageDestinationCreateWithData(buffer, format.identifier as CFString, 1, nil) else {
                        break
                    }
                    var destProps: [CFString: Any] = [kCGImageDestinationLossyCompressionQuality: quality]
                    if format == .jpeg {
                        destProps[kCGImageDestinationBackgroundColor] = CGColor(gray: 1, alpha: 1)
                    }
                    CGImageDestinationAddImage(destination, preparedImage, destProps as CFDictionary)
                    if CGImageDestinationFinalize(destination), buffer.length > 0, buffer.length <= budget {
                        let isWebP = format == .webP
                        return CompressedUserImage(
                            data: buffer as Data,
                            fileName: "\(baseName).\(isWebP ? "webp" : "jpg")",
                            mimeType: isWebP ? "image/webp" : "image/jpeg",
                            width: preparedImage.width,
                            height: preparedImage.height
                        )
                    }
                }
                if side == minimum { break }
                side = max(minimum, Int(Double(side) * 0.8))
            }
        }
        throw APIError.imageCompression
    }

    static func compress(
        fileURL: URL,
        policy: Policy,
        maxBytesOverride: Int? = nil,
        fileBaseName: String? = nil
    ) throws -> CompressedUserImage {
        let raw = try readBoundedData(from: fileURL)
        return try compress(raw, policy: policy, maxBytesOverride: maxBytesOverride, fileBaseName: fileBaseName)
    }

    // MARK: - 异步与批量压缩接口

    static func compressAsync(
        _ input: Data,
        policy: Policy,
        maxBytesOverride: Int? = nil,
        fileBaseName: String? = nil
    ) async throws -> CompressedUserImage {
        try await Task.detached(priority: .userInitiated) {
            try compress(input, policy: policy, maxBytesOverride: maxBytesOverride, fileBaseName: fileBaseName)
        }.value
    }

    static func compressAsync(
        fileURL: URL,
        policy: Policy,
        maxBytesOverride: Int? = nil,
        fileBaseName: String? = nil
    ) async throws -> CompressedUserImage {
        try await Task.detached(priority: .userInitiated) {
            try compress(fileURL: fileURL, policy: policy, maxBytesOverride: maxBytesOverride, fileBaseName: fileBaseName)
        }.value
    }

    /// 完整处理整批 URL；任一项失败或取消即整体抛错，绝不使用原图兜底或静默跳过。
    static func compressBatch(
        urls: [URL],
        policy: Policy,
        maxBytesOverride: Int? = nil
    ) async throws -> [CompressedUserImage] {
        var outputs: [CompressedUserImage] = []
        outputs.reserveCapacity(urls.count)
        for url in urls {
            try Task.checkCancellation()
            let item = try await compressAsync(fileURL: url, policy: policy, maxBytesOverride: maxBytesOverride)
            outputs.append(item)
        }
        return outputs
    }

    /// 完整处理整批 Data；任一项失败或取消即整体抛错，绝不使用原图兜底或静默跳过。
    static func compressBatch(
        dataList: [Data],
        policy: Policy,
        maxBytesOverride: Int? = nil
    ) async throws -> [CompressedUserImage] {
        var outputs: [CompressedUserImage] = []
        outputs.reserveCapacity(dataList.count)
        for data in dataList {
            try Task.checkCancellation()
            let item = try await compressAsync(data, policy: policy, maxBytesOverride: maxBytesOverride)
            outputs.append(item)
        }
        return outputs
    }

    // MARK: - 内部辅助

    private static func hasAlphaChannel(_ image: CGImage) -> Bool {
        switch image.alphaInfo {
        case .first, .last, .premultipliedFirst, .premultipliedLast, .alphaOnly:
            true
        default:
            false
        }
    }

    private static func normalizeSRGB(_ image: CGImage, flattenWhiteForJPEG: Bool) throws -> CGImage {
        let hasAlpha = hasAlphaChannel(image)
        if !hasAlpha && image.colorSpace?.name == CGColorSpace.sRGB {
            return image
        }
        let colorSpace = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
        let needsFlatten = flattenWhiteForJPEG && hasAlpha
        let alphaInfo: CGImageAlphaInfo = needsFlatten ? .noneSkipLast : (hasAlpha ? .premultipliedLast : .noneSkipLast)
        guard let context = CGContext(
            data: nil,
            width: image.width,
            height: image.height,
            bitsPerComponent: 8,
            bytesPerRow: 0,
            space: colorSpace,
            bitmapInfo: alphaInfo.rawValue
        ) else {
            return image
        }
        let rect = CGRect(x: 0, y: 0, width: image.width, height: image.height)
        if needsFlatten {
            context.setFillColor(red: 1, green: 1, blue: 1, alpha: 1)
            context.fill(rect)
        }
        context.draw(image, in: rect)
        return context.makeImage() ?? image
    }

    private static func sanitizedBaseName(_ custom: String?, defaultPrefix: String) -> String {
        guard let custom else {
            return "\(defaultPrefix)-\(UUID().uuidString.lowercased())"
        }
        let trimmed = custom.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            return "\(defaultPrefix)-\(UUID().uuidString.lowercased())"
        }
        let allowed = CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "-_"))
        let cleaned = trimmed.unicodeScalars.map { allowed.contains($0) ? Character($0) : "-" }
        let result = String(cleaned).trimmingCharacters(in: CharacterSet(charactersIn: "-"))
        return result.isEmpty ? "\(defaultPrefix)-\(UUID().uuidString.lowercased())" : result
    }
}

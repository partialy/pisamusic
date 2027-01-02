import Foundation
import ImageIO
import UniformTypeIdentifiers

/// 图片处理在调用任务所属的后台执行器执行，取消与结果校验随调用链传递。
nonisolated enum ImageProcessingTask {
    @concurrent static func run<Value: Sendable>(_ operation: @Sendable () throws -> Value) async throws -> Value {
        try Task.checkCancellation()
        let result = try operation()
        try Task.checkCancellation()
        return result
    }
}

/// 共享输入边界、方向修正与等比降采样。不同场景指定各自的输出尺寸。
nonisolated enum ImageThumbnailDecoder {
    static let maxSourceBytes = 32 * 1024 * 1024
    static let maxSourceDimension = 16_384
    static let maxSourcePixels = 32_000_000

    struct Source {
        let imageSource: CGImageSource
        let width: Int
        let height: Int
        let orientation: Int

        var orientedWidth: Int { (5...8).contains(orientation) ? height : width }
        var orientedHeight: Int { (5...8).contains(orientation) ? width : height }
    }

    static func validateDimensions(width: Int, height: Int, maxDimension: Int = maxSourceDimension) throws {
        guard width > 0, height > 0, width <= min(maxDimension, maxSourceDimension),
              height <= min(maxDimension, maxSourceDimension),
              Int64(width) * Int64(height) <= Int64(maxSourcePixels) else { throw APIError.imageInvalid }
    }

    static func validatedSource(_ data: Data, acceptedTypes: Set<UTType>? = nil,
                                maxDimension: Int = maxSourceDimension) throws -> Source {
        try Task.checkCancellation()
        guard !data.isEmpty, data.count <= maxSourceBytes,
              let source = CGImageSourceCreateWithData(data as CFData, [kCGImageSourceShouldCache: false] as CFDictionary),
              let identifier = CGImageSourceGetType(source), let type = UTType(identifier as String),
              acceptedTypes?.contains(type) ?? true,
              let info = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = info[kCGImagePropertyPixelWidth] as? Int,
              let height = info[kCGImagePropertyPixelHeight] as? Int else { throw APIError.imageInvalid }
        try validateDimensions(width: width, height: height, maxDimension: maxDimension)
        return .init(imageSource: source, width: width, height: height,
                     orientation: info[kCGImagePropertyOrientation] as? Int ?? 1)
    }

    static func thumbnail(_ source: Source, size: Int) throws -> CGImage {
        try Task.checkCancellation()
        guard size > 0 else { throw APIError.imageInvalid }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceThumbnailMaxPixelSize: min(size, max(source.width, source.height)),
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true
        ]
        guard let image = CGImageSourceCreateThumbnailAtIndex(source.imageSource, 0, options as CFDictionary) else {
            throw APIError.imageInvalid
        }
        try Task.checkCancellation()
        return image
    }

    static func decode(_ data: Data, size: Int, maxSourceDimension: Int? = nil, maxOutputDimension: Int = 1536) -> CGImage? {
        guard let source = try? validatedSource(data, maxDimension: maxSourceDimension ?? Self.maxSourceDimension) else { return nil }
        return try? thumbnail(source, size: min(size, maxOutputDimension))
    }
}

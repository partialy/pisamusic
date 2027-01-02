import Foundation
import UIKit
import ImageIO

/// 公共封面独立加载，按展示像素降采样并合并在途请求；不传账号 Cookie 或 Token。
@MainActor
final class ArtworkLoader {
    static let shared = ArtworkLoader()
    private let cache = NSCache<NSString, UIImage>()
    private let session: URLSession
    private var inFlight: [String: Task<UIImage?, Never>] = [:]

    private init() {
        cache.totalCostLimit = 64 * 1024 * 1024
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpShouldSetCookies = false
        configuration.httpCookieStorage = nil
        configuration.urlCredentialStorage = nil
        configuration.urlCache = nil
        configuration.timeoutIntervalForRequest = 12
        configuration.timeoutIntervalForResource = 20
        session = URLSession(configuration: configuration)
    }

    func image(candidates: [URL], size: Int) async -> UIImage? {
        for url in candidates.prefix(10) {
            guard !Task.isCancelled else { return nil }
            if let image = await image(url, size: size) { return image }
        }
        return nil
    }

    nonisolated private static func decode(_ data: Data, size: Int) -> CGImage? {
        let options: [CFString: Any] = [kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceThumbnailMaxPixelSize: min(1536, size), kCGImageSourceCreateThumbnailWithTransform: true]
        guard let source = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
    }

    private func image(_ url: URL, size: Int) async -> UIImage? {
        let key = "\(size)|\(url.absoluteString)"
        let privateQuery = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?.contains { item in
            ["token", "auth", "sign", "signature", "expires", "x-amz-signature"].contains(item.name.lowercased())
        } ?? false
        if !privateQuery, let cached = cache.object(forKey: key as NSString) { return cached }
        if let task = inFlight[key] { return await task.value }
        let task = Task<UIImage?, Never> {
            if url.isFileURL {
                guard LocalMediaPaths.permitsArtwork(url), let data = try? await Task.detached(priority: .utility, operation: { try Data(contentsOf: url) }).value,
                      data.count <= 16 * 1024 * 1024,
                      let image = await Task.detached(priority: .utility, operation: { Self.decode(data, size: size) }).value else { return nil }
                let result = UIImage(cgImage: image)
                cache.setObject(result, forKey: key as NSString, cost: image.width * image.height * 4)
                return result
            }
            var request = URLRequest(url: url)
            request.setValue("Mozilla/5.0 (iPhone; CPU iPhone OS 26_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148", forHTTPHeaderField: "User-Agent")
            request.setValue("image/avif,image/webp,image/*,*/*;q=0.8", forHTTPHeaderField: "Accept")
            if let referer = ArtworkReference.referer(for: url) { request.setValue(referer, forHTTPHeaderField: "Referer") }
            guard let (data, response) = try? await session.data(for: request),
                  let response = response as? HTTPURLResponse, (200...299).contains(response.statusCode),
                  data.count <= 16 * 1024 * 1024 else { return nil }
            guard let image = await Task.detached(priority: .utility, operation: { Self.decode(data, size: size) }).value else { return nil }
            let result = UIImage(cgImage: image)
            if !privateQuery { cache.setObject(result, forKey: key as NSString, cost: image.width * image.height * 4) }
            return result
        }
        inFlight[key] = task
        let image = await task.value
        inFlight[key] = nil
        return image
    }
}

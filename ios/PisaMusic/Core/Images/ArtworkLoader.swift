import Foundation
import UIKit
import ImageIO

/// 公共封面独立加载，按展示像素降采样并合并在途请求；不传账号 Cookie 或 Token。
@MainActor
final class ArtworkLoader {
    static let shared = ArtworkLoader()
    private final class DecodedArtwork {
        let image: UIImage
        let expires: Date
        init(_ image: UIImage, expires: Date) { self.image = image; self.expires = expires }
    }

    private let cache = NSCache<NSString, DecodedArtwork>()
    private let session: URLSession
    private var rawInFlight: [String: Task<(Data, Date?)?, Never>] = [:]
    private var memoryGeneration = 0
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

    func image(candidates: [URL], size: Int, publicArtwork: Bool = false) async -> UIImage? {
        for url in candidates.prefix(10) {
            guard !Task.isCancelled else { return nil }
            if let image = await image(url, size: size, publicArtwork: publicArtwork) { return image }
        }
        return nil
    }

    nonisolated private static func decode(_ data: Data, size: Int) -> CGImage? {
        let options: [CFString: Any] = [kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceThumbnailMaxPixelSize: min(1536, size), kCGImageSourceCreateThumbnailWithTransform: true]
        guard let source = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
    }

    private func image(_ url: URL, size: Int, publicArtwork: Bool) async -> UIImage? {
        let eligible = publicArtwork && Self.isPublicArtwork(url)
        let key = "\(eligible)|\(size)|\(url.absoluteString)"
        let privateQuery = Self.hasSensitiveQuery(url)
        let generation = memoryGeneration
        if !privateQuery, let cached = cache.object(forKey: key as NSString), cached.expires > .now { return cached.image }
        if let task = inFlight[key] { return await task.value }
        let task = Task<UIImage?, Never> {
            if url.isFileURL {
                guard LocalMediaPaths.permitsArtwork(url), let data = try? await Task.detached(priority: .utility, operation: { try Data(contentsOf: url) }).value,
                      data.count <= 16 * 1024 * 1024,
                      let image = await Task.detached(priority: .utility, operation: { Self.decode(data, size: size) }).value else { return nil }
                let result = UIImage(cgImage: image)
                if generation == memoryGeneration { cache.setObject(DecodedArtwork(result, expires: .now.addingTimeInterval(600)), forKey: key as NSString, cost: image.width * image.height * 4) }
                return result
            }
            guard let (data, expires) = await encodedImage(url, eligible: eligible) else { return nil }
            guard let image = await Task.detached(priority: .utility, operation: { Self.decode(data, size: size) }).value else {
                if eligible { await MediaCacheStore.shared.remove(MediaCacheKey(.images, url.absoluteString)) }
                return nil
            }
            let result = UIImage(cgImage: image)
            if let expires, generation == memoryGeneration { cache.setObject(DecodedArtwork(result, expires: expires), forKey: key as NSString, cost: image.width * image.height * 4) }
            return result
        }
        inFlight[key] = task
        let image = await task.value
        inFlight[key] = nil
        return image
    }

    func clearMemory() {
        memoryGeneration += 1
        cache.removeAllObjects()
    }

    private static func isPublicArtwork(_ url: URL) -> Bool {
        guard url.scheme == "https", url.user == nil, url.password == nil,
              let host = url.host?.lowercased(), host != APIEnvironment.current.baseURL.host?.lowercased() else { return false }
        // 仅已知公开音乐封面 CDN，避免把用户头像或私有歌单封面写入持久缓存。
        let domains = ["music.126.net", "kugou.com", "kgimg.com", "gtimg.cn", "qpic.cn", "qqmusic.qq.com", "kuwo.cn", "kwcdn.com", "migu.cn", "joox.com"]
        guard domains.contains(where: { host == $0 || host.hasSuffix("." + $0) }) else { return false }
        return !hasSensitiveQuery(url)
    }

    private static func hasSensitiveQuery(_ url: URL) -> Bool {
        let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? []
        return items.contains { item in
            let name = item.name.lowercased()
            return ["token", "auth", "sign", "expire", "credential", "secret", "key"].contains { name.contains($0) }
        }
    }

    private func encodedImage(_ url: URL, eligible: Bool) async -> (Data, Date?)? {
        let identity = url.absoluteString
        let requestKey = "\(eligible)|\(identity)"
        if let task = rawInFlight[requestKey] { return await task.value }
        let task = Task<(Data, Date?)?, Never> {
            let store = MediaCacheStore.shared
            let key = MediaCacheKey(.images, identity)
            let generation = await store.generation(.images)
            if eligible, let saved = await store.entry(for: key) { return (saved.data, saved.expires) }
            var request = URLRequest(url: url)
            request.setValue("Mozilla/5.0 (iPhone; CPU iPhone OS 26_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148", forHTTPHeaderField: "User-Agent")
            request.setValue("image/avif,image/webp,image/*,*/*;q=0.8", forHTTPHeaderField: "Accept")
            if let referer = ArtworkReference.referer(for: url) { request.setValue(referer, forHTTPHeaderField: "Referer") }
            guard let (data, response) = try? await session.data(for: request),
                  let response = response as? HTTPURLResponse, (200...299).contains(response.statusCode),
                  data.count <= 16 * 1024 * 1024 else { return nil }
            let lifetime = MediaCacheHTTPPolicy.lifetime(response, maximum: MediaCacheKind.images.lifetime)
            let safe = !Self.hasSensitiveQuery(url) && response.url.map { !Self.hasSensitiveQuery($0) } == true
            if eligible, safe, response.url.map(Self.isPublicArtwork) == true, let lifetime,
               await Task.detached(priority: .utility, operation: { Self.decode(data, size: 32) != nil }).value {
                await store.put(data, for: key, generation: generation, lifetime: lifetime)
            }
            return (data, safe ? lifetime.map { Date.now.addingTimeInterval(min($0, 600)) } : nil)
        }
        rawInFlight[requestKey] = task
        let result = await task.value
        rawInFlight[requestKey] = nil
        return result
    }

}

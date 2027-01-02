import Foundation
import UIKit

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
    private struct RawRequest {
        let id = UUID()
        let task: Task<(Data, Date?)?, Never>
        var consumers: Set<UUID>
    }

    private var rawInFlight: [String: RawRequest] = [:]
    private var memoryGeneration = 0
    private var inFlight: [String: Task<UIImage?, Never>] = [:]

    private init() {
        cache.totalCostLimit = 64 * 1024 * 1024
    }

    func image(candidates: [URL], size: Int, publicArtwork: Bool = false) async -> UIImage? {
        for url in candidates.prefix(10) {
            guard !Task.isCancelled else { return nil }
            if let image = await image(url, size: size, publicArtwork: publicArtwork) { return image }
        }
        return nil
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
                guard LocalMediaPaths.permitsArtwork(url), let data = try? await ImageProcessingTask.run({ try UserImageCompression.readBoundedData(from: url, maxBytes: 16 * 1024 * 1024) }),
                      let image = try? await ImageProcessingTask.run({ ImageThumbnailDecoder.decode(data, size: size) }) else { return nil }
                let result = UIImage(cgImage: image)
                if generation == memoryGeneration { cache.setObject(DecodedArtwork(result, expires: .now.addingTimeInterval(600)), forKey: key as NSString, cost: image.width * image.height * 4) }
                return result
            }
            guard let (data, expires) = await encodedImage(url, eligible: eligible) else { return nil }
            guard let image = try? await ImageProcessingTask.run({ ImageThumbnailDecoder.decode(data, size: size) }) else {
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

    /// 查看器可复用公开封面的原始有界数据，显示尺寸与缓存策略由各自场景决定。
    func encodedArtwork(_ url: URL) async -> Data? {
        await encodedImage(url, eligible: Self.isPublicArtwork(url))?.0
    }

    private func encodedImage(_ url: URL, eligible: Bool) async -> (Data, Date?)? {
        guard !Task.isCancelled else { return nil }
        let requestKey = "\(eligible)|\(url.absoluteString)"
        let consumer = UUID()
        let request: RawRequest
        if var existing = rawInFlight[requestKey] {
            existing.consumers.insert(consumer)
            rawInFlight[requestKey] = existing
            request = existing
        } else {
            let task = Task { await fetchEncodedImage(url, eligible: eligible) }
            request = RawRequest(task: task, consumers: [consumer])
            rawInFlight[requestKey] = request
        }
        let result = await withTaskCancellationHandler {
            await request.task.value
        } onCancel: {
            Task { @MainActor in releaseRawRequest(requestKey, id: request.id, consumer: consumer) }
        }
        releaseRawRequest(requestKey, id: request.id, consumer: consumer)
        return Task.isCancelled ? nil : result
    }

    private func releaseRawRequest(_ key: String, id: UUID, consumer: UUID) {
        guard var request = rawInFlight[key], request.id == id else { return }
        request.consumers.remove(consumer)
        if request.consumers.isEmpty {
            rawInFlight.removeValue(forKey: key)
            request.task.cancel()
        } else {
            rawInFlight[key] = request
        }
    }

    private func fetchEncodedImage(_ url: URL, eligible: Bool) async -> (Data, Date?)? {
        let store = MediaCacheStore.shared
        let key = MediaCacheKey(.images, url.absoluteString)
        let generation = await store.generation(.images)
        if eligible, let saved = await store.entry(for: key) { return (saved.data, saved.expires) }
        guard !Task.isCancelled,
              let (data, response) = try? await ImageDataLoader.shared.load(url, maxBytes: 16 * 1024 * 1024) else { return nil }
        let lifetime = MediaCacheHTTPPolicy.lifetime(response, maximum: MediaCacheKind.images.lifetime)
        let safe = !Self.hasSensitiveQuery(url) && response.url.map { !Self.hasSensitiveQuery($0) } == true
        if eligible, safe, response.url.map(Self.isPublicArtwork) == true, let lifetime,
           (try? await ImageProcessingTask.run({ ImageThumbnailDecoder.decode(data, size: 32) != nil })) == true,
           !Task.isCancelled {
            await store.put(data, for: key, generation: generation, lifetime: lifetime)
        }
        guard !Task.isCancelled else { return nil }
        return (data, safe ? lifetime.map { Date.now.addingTimeInterval(min($0, 600)) } : nil)
    }
}

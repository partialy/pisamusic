import Foundation
import AVFoundation
import UniformTypeIdentifiers

/// 仅在已成功取链后读取实际播放需要的 Range；不存 URL，也不提供离线授权。
nonisolated struct AudioCacheDescriptor: Sendable {
    let identity: String
}

nonisolated private struct AudioRange: Sendable {
    let data: Data
    let length: Int64
    let contentType: String
    let validator: String?
    let lifetime: TimeInterval?
}

actor AudioChunkSource {
    private static let chunkSize: Int64 = 256 * 1024
    private let url: URL
    private let descriptor: AudioCacheDescriptor
    private let session: URLSession
    private let cache: MediaCacheStore
    private var header: AudioRange?
    private var memory: [Int64: Data] = [:]
    private var order: [Int64] = []
    private var pending: [Int64: Task<AudioRange, Error>] = [:]
    private var cacheGeneration: UInt64?
    private var closed = false

    init(url: URL, descriptor: AudioCacheDescriptor, cache: MediaCacheStore) {
        self.url = url
        self.descriptor = descriptor
        self.cache = cache
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpShouldSetCookies = false
        configuration.httpCookieStorage = nil
        configuration.urlCredentialStorage = nil
        configuration.urlCache = nil
        configuration.timeoutIntervalForRequest = 10
        session = URLSession(configuration: configuration)
    }

    func info() async throws -> (Int64, String) {
        if let header { return (header.length, header.contentType) }
        if cacheGeneration == nil { cacheGeneration = await cache.generation(.audio) }
        let result = try await fetch(0)
        try Task.checkCancellation()
        guard !closed else { throw CancellationError() }
        header = result
        remember(result.data, at: 0)
        if let validator = result.validator, let cacheGeneration {
            await cache.put(result.data, for: key(validator, 0), generation: cacheGeneration, lifetime: result.lifetime)
        }
        return (result.length, result.contentType)
    }

    func read(offset: Int64, count: Int) async throws -> Data {
        let (length, _) = try await info()
        guard offset >= 0, offset < length, count > 0, !closed else { return Data() }
        let start = offset / Self.chunkSize * Self.chunkSize
        let data: Data
        if let saved = memory[start] { data = saved }
        else if let validator = header?.validator, let saved = await cache.data(for: key(validator, start)),
                Int64(saved.count) == min(Self.chunkSize, length - start) {
            data = saved
            remember(data, at: start)
        } else {
            let response = try await fetch(start)
            guard response.length == length, response.validator == header?.validator, !closed else { throw URLError(.cannotDecodeContentData) }
            data = response.data
            remember(data, at: start)
            if let validator = response.validator, let cacheGeneration {
                await cache.put(data, for: key(validator, start), generation: cacheGeneration, lifetime: response.lifetime)
            }
        }
        try Task.checkCancellation()
        let relative = Int(offset - start)
        return data.subdata(in: relative..<min(data.count, relative + count))
    }

    private func key(_ validator: String, _ offset: Int64) -> MediaCacheKey {
        .init(.audio, "v1|\(descriptor.identity)|\(validator)|\(offset)")
    }

    private func remember(_ data: Data, at offset: Int64) {
        memory[offset] = data
        order.removeAll { $0 == offset }
        order.append(offset)
        if order.count > 8 { memory.removeValue(forKey: order.removeFirst()) }
    }

    private func fetch(_ offset: Int64) async throws -> AudioRange {
        if let task = pending[offset] { return try await task.value }
        let task = Task { try await Self.request(url: url, session: session, offset: offset) }
        pending[offset] = task
        defer { pending[offset] = nil }
        return try await task.value
    }

    func close() {
        closed = true
        pending.values.forEach { $0.cancel() }
        pending.removeAll()
        session.invalidateAndCancel()
        memory.removeAll()
    }

    private static func request(url: URL, session: URLSession, offset: Int64) async throws -> AudioRange {
        var request = URLRequest(url: url)
        request.setValue("bytes=\(offset)-\(offset + chunkSize - 1)", forHTTPHeaderField: "Range")
        request.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
        let (bytes, response) = try await session.bytes(for: request)
        guard let http = response as? HTTPURLResponse, http.statusCode == 206,
              let range = http.value(forHTTPHeaderField: "Content-Range"), range.hasPrefix("bytes ") else {
            bytes.task.cancel()
            throw URLError(.badServerResponse)
        }
        let fields = range.dropFirst(6).split(whereSeparator: { $0 == "-" || $0 == "/" })
        guard fields.count == 3, let start = Int64(fields[0]), let end = Int64(fields[1]), let total = Int64(fields[2]),
              start == offset, end >= start, end < total, end - start + 1 == min(chunkSize, total - offset),
              let mime = http.mimeType, let type = UTType(mimeType: mime), type.conforms(to: .audio) else {
            bytes.task.cancel()
            throw URLError(.cannotDecodeContentData)
        }
        var data = Data()
        data.reserveCapacity(Int(end - start + 1))
        for try await byte in bytes {
            if data.count >= end - start + 1 { bytes.task.cancel(); throw URLError(.badServerResponse) }
            data.append(byte)
        }
        guard data.count == end - start + 1 else { throw URLError(.networkConnectionLost) }
        let lifetime = MediaCacheHTTPPolicy.lifetime(http, maximum: MediaCacheKind.audio.lifetime)
        let etag = http.value(forHTTPHeaderField: "ETag").flatMap { $0.hasPrefix("W/") ? nil : $0 }
        let stamp = etag ?? http.value(forHTTPHeaderField: "Last-Modified")
        let validator = lifetime.flatMap { _ in stamp.map { "\(http.url?.host ?? "")|\(http.url?.path ?? "")|\($0)|\(total)" } }
        return .init(data: data, length: total, contentType: type.identifier, validator: validator, lifetime: lifetime)
    }
}

/// AVFoundation 只在请求字节时驱动加载，回调队列与播放器一致，网络及磁盘均在 actor 中运行。
@MainActor
final class AudioCacheLoader: NSObject, AVAssetResourceLoaderDelegate {
    private let source: AudioChunkSource
    private var tasks: [ObjectIdentifier: Task<Void, Never>] = [:]

    init(url: URL, descriptor: AudioCacheDescriptor) {
        source = AudioChunkSource(url: url, descriptor: descriptor, cache: .shared)
    }

    func asset() -> AVURLAsset {
        let asset = AVURLAsset(url: URL(string: "pisa-media://playback/audio")!)
        asset.resourceLoader.setDelegate(self, queue: .main)
        return asset
    }

    nonisolated func resourceLoader(_ resourceLoader: AVAssetResourceLoader, shouldWaitForLoadingOfRequestedResource request: AVAssetResourceLoadingRequest) -> Bool {
        MainActor.assumeIsolated { start(request) }
        return true
    }

    nonisolated func resourceLoader(_ resourceLoader: AVAssetResourceLoader, didCancel request: AVAssetResourceLoadingRequest) {
        MainActor.assumeIsolated { tasks.removeValue(forKey: ObjectIdentifier(request))?.cancel() }
    }

    private func start(_ request: AVAssetResourceLoadingRequest) {
        let id = ObjectIdentifier(request)
        tasks[id] = Task { [weak self] in
            guard let self else { return }
            defer { tasks[id] = nil }
            do {
                let (length, type) = try await source.info()
                try Task.checkCancellation()
                if let info = request.contentInformationRequest {
                    info.contentType = type
                    info.contentLength = length
                    info.isByteRangeAccessSupported = true
                }
                if let data = request.dataRequest {
                    var offset = max(data.currentOffset, data.requestedOffset)
                    let end = data.requestsAllDataToEndOfResource ? length : min(length, data.requestedOffset + Int64(data.requestedLength))
                    while offset < end {
                        let part = try await source.read(offset: offset, count: Int(min(end - offset, 256 * 1024)))
                        try Task.checkCancellation()
                        guard !part.isEmpty else { throw URLError(.cannotDecodeContentData) }
                        data.respond(with: part)
                        offset += Int64(part.count)
                    }
                }
                if !Task.isCancelled { request.finishLoading() }
            } catch {
                if !Task.isCancelled { request.finishLoading(with: error) }
            }
        }
    }

    func stop() {
        tasks.values.forEach { $0.cancel() }
        tasks.removeAll()
        Task { await source.close() }
    }
}

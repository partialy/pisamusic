import Foundation

protocol LyricLoading {
    func lyrics(for track: TrackSummary) async throws -> LyricDocument?
}

/// 统一歌词接口，页面只消费已经解析的歌词文档。
@MainActor
final class LyricRepository: LyricLoading {
    private let system: SystemAPIClient
    private let gateway: MusicGatewayClient
    private let transport = APITransport()

    private struct Entry {
        let key: String
        let document: LyricDocument
        let expires: Date
    }
    private var cache: [Entry] = []

    init(system: SystemAPIClient, gateway: MusicGatewayClient) {
        self.system = system
        self.gateway = gateway
    }

    func lyrics(for track: TrackSummary) async throws -> LyricDocument? {
        if let media = track.localMedia {
            guard let url = media.lyricURL else { return nil }
            let text: String? = try await Task.detached(priority: .utility) {
                let values = try url.resourceValues(forKeys: [.fileSizeKey])
                guard let size = values.fileSize, size <= 1024 * 1024 else { return nil }
                let data = try Data(contentsOf: url)
                return String(data: data, encoding: .utf8) ?? String(data: data, encoding: .utf16)
            }.value
            guard let text else { return nil }
            return await parse(text, format: .lrc)
        }
        guard let source = track.syncSource.flatMap(MusicSource.init(rawValue:)),
              let id = track.syncID, !id.isEmpty, track.playable != false else { return nil }
        guard source != .local else { return nil }
        let configuration = try await gateway.configuration()
        try Task.checkCancellation()
        if let capability = configuration.musicSources?.sources?[source.rawValue],
           capability.enabled == false || (source != .cloud && capability.capabilities.map({ !$0.contains("lyrics") }) == true) { return nil }
        if source == .cloud { return try await cloud(id) }

        let base: URL?
        switch source {
        case .kg: base = configuration.endpoint("kgBaseUrl")
        case .kgLite: base = configuration.sourceBaseURL(source.rawValue)
        case .wy: base = configuration.endpoint("wyBaseUrl")
        default: base = configuration.sourceBaseURL(source.rawValue) ?? configuration.endpoint("msBaseUrl")
        }
        guard let base else { return nil }
        let extra = source.playbackFields(track.musicServiceExtra) ?? [:]
        let key = "\(source.rawValue)|\(base.absoluteString)|\(id)|\(extra.sorted { $0.key < $1.key })"
        cache.removeAll { $0.expires < .now }
        if let index = cache.firstIndex(where: { $0.key == key }) {
            let entry = cache.remove(at: index)
            cache.append(entry)
            return entry.document
        }

        let document: LyricDocument?
        switch source {
        case .kg, .kgLite: document = try await kg(id, base: base, configuration: configuration)
        case .wy: document = try await wy(id, base: base, configuration: configuration)
        case .qq: document = try await qq(track, id: id, base: base, configuration: configuration)
        case .kw, .soda, .migu, .fivesing, .joox, .qianqian:
            document = try await musicService(track, source: source, id: id, base: base, configuration: configuration)
        default: document = nil
        }
        try Task.checkCancellation()
        if let document {
            cache.append(.init(key: key, document: document, expires: .now.addingTimeInterval(1800)))
            if cache.count > 16 { cache.removeFirst(cache.count - 16) }
        }
        return document
    }

    private func kg(_ id: String, base: URL, configuration: GatewayBootstrap) async throws -> LyricDocument? {
        let search: KGSearch = try await get(base, "search/lyric", ["hash": id], configuration)
        guard let candidate = search.candidates?.first, !candidate.id.isEmpty, !candidate.accesskey.isEmpty else { return nil }
        var previous: LyricDocument?
        for format: LyricFormat in [.krc, .lrc] {
            try Task.checkCancellation()
            do {
                let response: KGResponse = try await get(base, "lyric",
                    ["id": candidate.id, "accesskey": candidate.accesskey, "fmt": format.rawValue, "decode": "true"], configuration)
                if let text = response.decodeContent, let document = await parse(text, format: format) {
                    if document.hasWordTiming || format == .lrc { return document }
                    previous = document
                }
            } catch is CancellationError { throw CancellationError() }
            catch {
                if format == .lrc, previous == nil { throw error }
            }
        }
        return previous
    }

    private func wy(_ id: String, base: URL, configuration: GatewayBootstrap) async throws -> LyricDocument? {
        let response: WYResponse = try await get(base, "lyric/new", ["id": id], configuration)
        guard response.code == nil || response.code == 200 else { throw APIError.invalidResponse }
        if let yrc = response.yrc?.lyric, let document = await parse(yrc, format: .yrc,
            translation: response.ytlrc?.nonEmpty ?? response.tlyric?.nonEmpty,
            romanization: response.yromalrc?.nonEmpty ?? response.romalrc?.nonEmpty), document.hasWordTiming { return document }
        guard let text = response.lrc?.lyric else { return nil }
        return await parse(text, format: .lrc, translation: response.tlyric?.nonEmpty ?? response.ytlrc?.nonEmpty,
                           romanization: response.romalrc?.nonEmpty ?? response.yromalrc?.nonEmpty)
    }

    private func qq(_ track: TrackSummary, id: String, base: URL, configuration: GatewayBootstrap) async throws -> LyricDocument? {
        // 安卓使用 QQ 的逐字接口，数字 ID 需先取得对应的 songmid。
        var options: [String: String] = [:]
        if let type = track.musicServiceExtra?["song_type"], let value = Int(type), (0...1000).contains(value) {
            options["song_type"] = type
        }
        do {
            if let mid = try await qqMid(track, id: id, base: base, options: options, configuration: configuration) {
                for format: LyricFormat in [.qrc, .lrc] {
                    var query = options
                    query["qrc"] = format == .qrc ? "true" : "false"
                    query["trans"] = "true"; query["roma"] = "true"
                    let response: ServiceResponse<QQNative> = try await get(base, "qq/song/\(mid)/lyric", query, configuration)
                    if response.valid, let data = response.data, let text = data.lyric,
                       let document = await parse(text, format: format, translation: data.trans, romanization: data.roma) { return document }
                }
            }
        } catch is CancellationError { throw CancellationError() }
        catch let error as APIError where [404, 405, 501].contains(error.httpStatus ?? 0) {}
        // 兼容仅提供统一音乐微服务的部署。
        let request = makeRequest(track, source: .qq, id: id)
        let response: ServiceResponse<QQStructured> = try await post(base, "api/v1/lib/song/lyric/qq", request, configuration)
        guard response.valid, let data = response.data, let original = data.original else { return nil }
        return await parse(original, format: data.format.flatMap(LyricFormat.init(rawValue:)),
                           translation: data.translation, romanization: data.romanization)
    }

    private func qqMid(_ track: TrackSummary, id: String, base: URL, options: [String: String],
                       configuration: GatewayBootstrap) async throws -> String? {
        func valid(_ value: String) -> Bool {
            value.range(of: "^[A-Za-z0-9]{1,32}$", options: .regularExpression) != nil &&
                value.range(of: "^[0-9]{1,20}$", options: .regularExpression) == nil
        }
        if let mid = track.musicServiceExtra?["songmid"], valid(mid) { return mid }
        if valid(id) { return id }
        guard id.range(of: "^[0-9]{1,20}$", options: .regularExpression) != nil else { return nil }
        var query = options
        query["value"] = id
        let response: ServiceResponse<QQSongQuery> = try await get(base, "qq/song/query_song", query, configuration)
        guard response.valid else { return nil }
        return response.data?.tracks?.first(where: { $0.id.map(String.init) == id && $0.mid.map(valid) == true })?.mid
    }

    private func musicService(_ track: TrackSummary, source: MusicSource, id: String, base: URL, configuration: GatewayBootstrap) async throws -> LyricDocument? {
        let response: ServiceResponse<String> = try await post(base, "api/v1/lib/song/lyric",
            makeRequest(track, source: source, id: id), configuration)
        guard response.valid, let text = response.data else { return nil }
        return await parse(text)
    }

    private func makeRequest(_ track: TrackSummary, source: MusicSource, id: String) -> SongRequest {
        var extra = source.playbackFields(track.musicServiceExtra) ?? [:]
        switch source {
        case .kw: extra["rid"] = id
        case .qq:
            if id.range(of: "^[0-9]{1,20}$", options: .regularExpression) != nil { extra["song_id"] = id }
            else { extra["songmid"] = extra["songmid"] ?? id }
        case .soda: extra["track_id"] = id
        case .qianqian: extra["tsid"] = id
        case .joox: extra["songid"] = id
        case .fivesing:
            let parts = id.split(separator: "|")
            if parts.count == 2 { extra["songid"] = String(parts[0]); extra["songtype"] = String(parts[1]) }
        default: break
        }
        let duration = track.duration.isFinite && track.duration > 0 && track.duration < 86400 ? Int(track.duration) : nil
        return .init(platform: source.rawValue, song: .init(id: id, source: source == .kw ? "kuwo" : source.rawValue,
            extra: extra.isEmpty ? nil : extra, name: track.title, artist: track.artist, album: track.album, duration: duration))
    }

    private func cloud(_ id: String) async throws -> LyricDocument? {
        guard UUID(uuidString: id) != nil else { return nil }
        let response: CloudResponse
        do {
            response = try await system.request(.get, path: "/api/cloud-music/tracks/\(id)/lyrics-url",
                query: [.init(name: "includeText", value: "1")])
        } catch let error as APIError where error.httpStatus == 404 { return nil }
        let format = response.format.flatMap(LyricFormat.init(rawValue:))
        if let text = response.text, !text.isEmpty { return await parse(text, format: format, plain: true) }
        guard let url = URL(string: response.url), url.user == nil, url.password == nil,
              url.scheme == "https" || (system.environment == .debug && url.scheme == "http") else { throw APIError.invalidResponse }
        let (data, status) = try await transport.send(URLRequest(url: url))
        guard status.statusCode == 200, data.count <= 2 * 1024 * 1024,
              let text = String(data: data, encoding: .utf8) else { throw APIError.invalidResponse }
        return await parse(text, format: format, plain: true)
    }

    private func get<Value: Decodable>(_ base: URL, _ path: String, _ query: [String: String], _ configuration: GatewayBootstrap) async throws -> Value {
        var components = URLComponents(url: base.appending(path: path), resolvingAgainstBaseURL: false)
        components?.queryItems = query.sorted { $0.key < $1.key }.map { .init(name: $0.key, value: $0.value) }
        if let query = components?.percentEncodedQuery { components?.percentEncodedQuery = query.replacingOccurrences(of: "+", with: "%2B") }
        guard let url = components?.url else { throw APIError.invalidRequest }
        return try await gateway.request(.get, url: url, snapshot: configuration)
    }

    private func post<Value: Decodable>(_ base: URL, _ path: String, _ body: SongRequest, _ configuration: GatewayBootstrap) async throws -> Value {
        try await gateway.request(.post, url: base.appending(path: path), body: JSONEncoder().encode(body), snapshot: configuration)
    }

    private func parse(_ text: String, format: LyricFormat? = nil, translation: String? = nil,
                       romanization: String? = nil, plain: Bool = false) async -> LyricDocument? {
        let worker = Task.detached(priority: .utility) {
            LyricParser.parse(text, preferred: format, translation: translation, romanization: romanization, allowsPlainText: plain)
        }
        return await withTaskCancellationHandler {
            await worker.value
        } onCancel: {
            worker.cancel()
        }
    }
}

private struct KGSearch: Decodable {
    struct Candidate: Decodable {
        let id: String
        let accesskey: String
        init(from decoder: Decoder) throws {
            let values = try decoder.container(keyedBy: CodingKeys.self)
            if let text = try? values.decode(String.self, forKey: .id) { id = text }
            else { id = String(try values.decode(Int64.self, forKey: .id)) }
            accesskey = try values.decode(String.self, forKey: .accesskey)
        }
        private enum CodingKeys: String, CodingKey { case id, accesskey }
    }
    let candidates: [Candidate]?
}
private struct KGResponse: Decodable { let decodeContent: String? }
private struct WYResponse: Decodable {
    struct Text: Decodable {
        let lyric: String?
        var nonEmpty: String? { lyric.flatMap { $0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : $0 } }
    }
    let code: Int?
    let lrc: Text?
    let yrc: Text?
    let tlyric: Text?
    let romalrc: Text?
    let ytlrc: Text?
    let yromalrc: Text?
}
private struct QQStructured: Decodable { let format: String?; let original: String?; let translation: String?; let romanization: String? }
private struct QQSongQuery: Decodable {
    struct Song: Decodable { let id: Int64?; let mid: String? }
    let tracks: [Song]?
}
private struct QQNative: Decodable { let lyric: String?; let trans: String?; let roma: String? }
private struct ServiceResponse<Value: Decodable>: Decodable {
    let code: Int?
    let success: Bool?
    let data: Value?
    var valid: Bool { success != false && (code == nil || code == 0 || code == 200) }
}
private struct SongRequest: Encodable {
    struct Song: Encodable {
        let id: String; let source: String; let extra: [String: String]?
        let name: String; let artist: String; let album: String; let duration: Int?
    }
    let platform: String
    let song: Song
}
private struct CloudResponse: Decodable { let url: String; let format: String?; let text: String? }

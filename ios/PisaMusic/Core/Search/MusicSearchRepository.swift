import Foundation

/// 搜索仅经自有 Server 和 Bootstrap 授权的签名网关；不携带第三方凭据。
final class MusicSearchRepository: MusicSearchLoading {
    private let system: SystemAPIClient
    private let gateway: MusicGatewayClient
    private let pageSize = 30

    init(system: SystemAPIClient, gateway: MusicGatewayClient) {
        self.system = system
        self.gateway = gateway
    }

    func availableSources() async throws -> [SearchSourceOption] {
        options(try await gateway.configuration())
    }

    private func options(_ config: GatewayBootstrap) -> [SearchSourceOption] {
        MusicSearchSource.allCases.compactMap { source in
            guard permits(source.service, "search", config),
                  source != .kuwo || config.musicSources?.kuwo?.legacySearch != false,
                  source != .kuwoMusicService || config.musicSources?.kuwo?.musicServiceSearch != false,
                  source == .kuwo || base(for: source.service, config) != nil else { return nil }
            var scopes: [SearchScope] = [.tracks]
            if source.supportsPlaylists && permitsPlaylist(source.service, config) { scopes.append(.playlists) }
            if source.supportsArtists { scopes.append(.artists) }
            return .init(source: source, scopes: scopes)
        }
    }

    func hotSearches() async throws -> [String] {
        let config = try await gateway.configuration()
        guard permits(.kg, "search", config) else { return [] }
        let data = try await get(.kg, "search/hot", [:], config).kgData()
        guard let groups = data.array("list") else { throw APIError.invalidResponse }
        return uniqueStrings(groups.flatMap { $0["keywords"].items ?? [] }.compactMap { $0.string("keyword") })
    }

    func suggestions(keyword: String) async throws -> [String] {
        let config = try await gateway.configuration()
        guard permits(.kg, "search", config), !keyword.isEmpty, keyword.count <= 200 else { return [] }
        let data = try await get(.kg, "search/suggest", ["keywords": keyword], config).kgData()
        let terms: [String]
        if let groups = data.items {
            terms = groups.filter { $0.string("LableName") == nil }.flatMap { $0["RecordDatas"].items ?? [] }
                .compactMap { $0.string("HintInfo") }
        } else if let rows = data.array("lists") {
            terms = rows.compactMap { row in row.string("SongName").map { $0 + (row.string("songname_suffix") ?? "") } }
        } else { throw APIError.invalidResponse }
        return Array(uniqueStrings(terms).prefix(12))
    }

    func search(_ request: SearchRequest, offset: Int) async throws -> SearchPage {
        guard !request.keyword.isEmpty, request.keyword.count <= 200, (0...100_000).contains(offset) else { throw APIError.invalidRequest }
        let config = try await gateway.configuration()
        guard options(config).contains(where: { $0.source == request.source && $0.scopes.contains(request.scope) }) else {
            throw PlaybackLinkError.unavailableSource
        }
        let source = request.source
        let serviceSearch = ![MusicSearchSource.kugou, .kugouLite, .netease, .qq, .kuwo].contains(source)
        let limit = serviceSearch ? 20 : pageSize
        let page = offset / limit + 1
        let keyword = request.keyword
        let rows: [SearchPayload]
        let hasMore: Bool
        switch source {
        case .kugou, .kugouLite:
            let type = request.scope == .tracks ? "song" : (request.scope == .playlists ? "special" : "author")
            let data = try await get(source.service, "search", ["keywords": keyword, "page": String(page), "pagesize": String(pageSize), "type": type], config).kgData()
            rows = try items(data, "lists")
            hasMore = more(rows, offset, total: data.count("total"))
        case .netease:
            let type = request.scope == .tracks ? "1" : (request.scope == .playlists ? "1000" : "100")
            let data = try await get(.wy, "cloudSearch", ["keywords": keyword, "offset": String(offset), "limit": String(pageSize), "type": type], config).wyResult()
            let key = request.scope == .tracks ? "songs" : (request.scope == .playlists ? "playlists" : "artists")
            let totalKey = request.scope == .tracks ? "songCount" : (request.scope == .playlists ? "playlistCount" : "artistCount")
            rows = try items(data, key, emptyIfTotal: data.count(totalKey))
            hasMore = more(rows, offset, total: data.count(totalKey))
        case .qq:
            let type = request.scope == .tracks ? "0" : (request.scope == .playlists ? "3" : "1")
            let data = try await get(.qq, "qq/search/search_by_type", ["keyword": keyword, "search_type": type, "page": String(page), "num": String(pageSize), "highlight": "false"], config).checkedData()
            let key = request.scope == .tracks ? "song" : (request.scope == .playlists ? "songlist" : "singer")
            rows = try items(data, key, emptyIfTotal: data.count("total_num"))
            hasMore = data.count("nextpage").map { $0 > page } == true || more(rows, offset, total: data.count("total_num"))
        case .kuwo:
            let data: SearchPayload = try await system.request(.get, path: "/api/music/v2/kw/song/search", query: queryItems(["keywords": keyword, "offset": String(offset), "limit": String(pageSize)]))
            guard data["offset"].integer == offset, let flag = data["hasMore"].flag else { throw APIError.invalidResponse }
            rows = try items(data, "list")
            hasMore = flag
        default:
            let path = request.scope == .playlists ? "api/v1/lib/playlist/search" : "api/v1/lib/song/search"
            let data = try await get(source.service, path, ["platform": source.service.rawValue, "keyword": keyword, "page": String(page), "limit": String(limit)], config).checkedData(requireSuccess: true, emptyListAllowed: true)
            guard let result = data.items else { throw APIError.invalidResponse }
            rows = result
            hasMore = !rows.isEmpty
        }
        var result = MusicSearchResults()
        switch request.scope {
        case .tracks: result.tracks = unique(rows.compactMap { SearchMappers.track($0, source: source) })
        case .playlists: result.playlists = unique(rows.compactMap { SearchMappers.collection($0, source: source, artist: false) })
        case .artists: result.artists = unique(rows.compactMap { SearchMappers.collection($0, source: source, artist: true) })
        }
        guard rows.isEmpty || !result.isEmpty else { throw APIError.invalidResponse }
        return .init(results: result, nextOffset: hasMore && !rows.isEmpty ? offset + limit : nil)
    }

    func collectionTracks(_ reference: MusicCollectionReference, offset: Int) async throws -> HomeTrackPage {
        guard let key = SearchCollectionKey(reference), SearchMappers.validCollectionID(key.id, source: key.source, artist: key.artist),
              (0...100_000).contains(offset) else { throw APIError.invalidRequest }
        let config = try await gateway.configuration()
        guard let option = options(config).first(where: { $0.source.service == key.source && $0.scopes.contains(key.artist ? .artists : .playlists) }) else {
            throw PlaybackLinkError.unavailableSource
        }
        let page = offset / pageSize + 1
        let rows: [SearchPayload]
        let total: Int?
        let hasMore: Bool
        switch key.source {
        case .kg:
            let path = key.artist ? "artist/audios/new" : "playlist/track/all"
            var params = ["id": key.id, "page": String(page), "pagesize": String(pageSize)]
            if key.artist { params["sort"] = "hot" }
            let data = try await get(.kg, path, params, config).kgData()
            guard let list = data.array("songs", "info") else { throw APIError.invalidResponse }
            rows = list
            total = data.count("total", "count")
            hasMore = more(rows, offset, total: key.artist ? total : nil)
        case .wy:
            let path = key.artist ? "artist/songs" : "playlist/track/all"
            var params = ["id": key.id, "offset": String(offset), "limit": String(pageSize)]
            if key.artist { params["order"] = "hot" }
            let data = try await get(.wy, path, params, config)
            guard data["code"].integer == 200 else { throw APIError.invalidResponse }
            rows = try items(data, "songs")
            total = data.count("total")
            hasMore = data["more"].flag ?? more(rows, offset, total: total)
        case .qq:
            let path = key.artist ? "qq/singer/\(key.id)/songs" : "qq/songlist/\(key.id)/detail"
            var params = ["page": String(page), "num": String(pageSize)]
            if key.artist { params["order"] = "1" }
            let data = try await get(.qq, path, params, config).checkedData()
            rows = try items(data, key.artist ? "song_list" : "songs")
            total = data.count("total", "total_num")
            hasMore = data["hasmore"].flag ?? data["has_more"].flag ?? more(rows, offset, total: total)
        default:
            guard !key.artist, offset == 0 else { throw APIError.invalidRequest }
            let data = try await get(key.source, "api/v1/lib/playlist/tracks", ["platform": key.source.rawValue, "id": key.id], config).checkedData(requireSuccess: true, emptyListAllowed: true)
            guard let list = data.items else { throw APIError.invalidResponse }
            rows = list; total = rows.count; hasMore = false
        }
        let tracks = unique(rows.compactMap { SearchMappers.track($0, source: option.source) })
        guard rows.isEmpty || !tracks.isEmpty else { throw APIError.invalidResponse }
        return .init(tracks: tracks, total: total, nextOffset: hasMore && !rows.isEmpty ? offset + pageSize : nil)
    }

    private func permits(_ source: MusicSource, _ capability: String, _ config: GatewayBootstrap) -> Bool {
        guard let entry = config.musicSources?.sources?[source.rawValue] else { return false }
        return entry.enabled == true && entry.capabilities?.contains(capability) == true
    }

    private func permitsPlaylist(_ source: MusicSource, _ config: GatewayBootstrap) -> Bool {
        if source == .kg || source == .wy { return permits(source, "playlist", config) }
        return permits(source, "playlistSearch", config) && permits(source, "playlistTracks", config)
    }

    private func base(for source: MusicSource, _ config: GatewayBootstrap) -> URL? {
        switch source {
        case .kg: config.endpoint("kgBaseUrl")
        case .wy: config.endpoint("wyBaseUrl")
        case .kgLite: config.sourceBaseURL(source.rawValue)
        default: config.sourceBaseURL(source.rawValue) ?? config.endpoint("msBaseUrl")
        }
    }

    private func get(_ source: MusicSource, _ path: String, _ params: [String: String], _ config: GatewayBootstrap) async throws -> SearchPayload {
        guard let base = base(for: source, config), var components = URLComponents(url: base.appendingPathComponent(path), resolvingAgainstBaseURL: false) else {
            throw APIError.invalidRequest
        }
        components.queryItems = queryItems(params)
        guard let target = components.url else { throw APIError.invalidRequest }
        return try await gateway.request(.get, url: target, snapshot: config)
    }

    private func queryItems(_ params: [String: String]) -> [URLQueryItem] {
        params.sorted { $0.key < $1.key }.map { .init(name: $0.key, value: $0.value) }
    }

    private func items(_ data: SearchPayload, _ key: String, emptyIfTotal: Int? = nil) throws -> [SearchPayload] {
        if let rows = data[key].items { return rows }
        if emptyIfTotal == 0 { return [] }
        throw APIError.invalidResponse
    }

    private func more(_ rows: [SearchPayload], _ offset: Int, total: Int?) -> Bool {
        guard !rows.isEmpty else { return false }
        if let total, total > 0 { return offset + rows.count < total }
        return rows.count >= pageSize
    }

    private func unique<T: Identifiable>(_ rows: [T]) -> [T] {
        var seen = Set<T.ID>()
        return rows.filter { seen.insert($0.id).inserted }
    }

    private func uniqueStrings(_ rows: [String]) -> [String] {
        var seen = Set<String>()
        return rows.filter { seen.insert($0).inserted }
    }
}

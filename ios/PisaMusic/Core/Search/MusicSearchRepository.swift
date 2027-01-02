import Foundation

/// 搜索默认按 `apiRouteMode == .direct` 走官方直连（KG/KL/WY/QQ），
/// 仅单曲搜索在直连遇到网络错误、408 或 5xx 时按安卓 `DIRECT_WITH_SEARCH_FALLBACK` 自动回退自有网关；
/// 酷我与其他 `music-service` 音源保持原路由，全程不携带第三方凭据。
final class MusicSearchRepository: MusicSearchLoading {
    private let system: SystemAPIClient
    private let gateway: MusicGatewayClient
    private let native: NativeMusicClient
    private let qqNative: QQNativeClient
    private let pageSize = 30
    private let publicPlaylists: PublicPlaylistRepository

    init(
        system: SystemAPIClient,
        gateway: MusicGatewayClient,
        publicPlaylists: PublicPlaylistRepository,
        native: NativeMusicClient,
        qqNative: QQNativeClient
    ) {
        self.system = system
        self.gateway = gateway
        self.publicPlaylists = publicPlaylists
        self.native = native
        self.qqNative = qqNative
    }

    func availableSources() async throws -> [SearchSourceOption] {
        options(try await gateway.configuration())
    }

    private func options(_ config: GatewayBootstrap) -> [SearchSourceOption] {
        MusicSearchSource.allCases.compactMap { source in
            let supportsDirect = [.kugou, .kugouLite, .netease, .qq].contains(source) && config.apiRouteMode == .direct
            guard permits(source.service, "search", config),
                  source != .kuwo || config.musicSources?.kuwo?.legacySearch != false,
                  source != .kuwoMusicService || config.musicSources?.kuwo?.musicServiceSearch != false,
                  source == .kuwo || supportsDirect || gateway.sourceBaseURL(source.service, snapshot: config) != nil else { return nil }
            var scopes: [SearchScope] = [.tracks]
            if source.supportsPlaylists && permitsPlaylist(source.service, config) { scopes.append(.playlists) }
            if source.supportsArtists { scopes.append(.artists) }
            return .init(source: source, scopes: scopes)
        }
    }

    func hotSearches() async throws -> [String] {
        let config = try await gateway.configuration()
        guard permits(.kg, "search", config) else { return [] }
        let terms: [String]
        if config.apiRouteMode == .direct {
            terms = try await native.kgHotSearches()
        } else {
            let data = try await get(.kg, "search/hot", [:], config).kgData()
            guard let groups = data.array("list") else { throw APIError.invalidResponse }
            terms = uniqueStrings(groups.flatMap { $0["keywords"].items ?? [] }.compactMap { $0.string("keyword") })
        }
        try gateway.requireCurrentRouting(config)
        return terms
    }

    func suggestions(keyword: String) async throws -> [String] {
        let config = try await gateway.configuration()
        guard permits(.kg, "search", config), !keyword.isEmpty, keyword.count <= 200 else { return [] }
        let terms: [String]
        if config.apiRouteMode == .direct {
            terms = try await native.kgSearchSuggestions(keyword: keyword)
        } else {
            let data = try await get(.kg, "search/suggest", ["keywords": keyword], config).kgData()
            let raw: [String]
            if let groups = data.items {
                raw = groups.filter { $0.string("LableName") == nil }.flatMap { $0["RecordDatas"].items ?? [] }
                    .compactMap { $0.string("HintInfo") }
            } else if let rows = data.array("lists") {
                raw = rows.compactMap { row in row.string("SongName").map { $0 + (row.string("songname_suffix") ?? "") } }
            } else { throw APIError.invalidResponse }
            terms = Array(uniqueStrings(raw).prefix(12))
        }
        try gateway.requireCurrentRouting(config)
        return terms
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
        let useDirect = config.apiRouteMode == .direct && [.kugou, .kugouLite, .netease, .qq].contains(source)
        let allowFallback = useDirect && request.scope == .tracks && gateway.sourceBaseURL(source.service, snapshot: config) != nil

        let (rows, hasMore): ([SearchPayload], Bool)
        if useDirect {
            do {
                (rows, hasMore) = try await searchDirect(request, page: page, offset: offset, limit: limit)
            } catch let error where allowFallback && Self.canFallbackToGateway(error) {
                try gateway.requireCurrentRouting(config)
                (rows, hasMore) = try await searchGateway(request, page: page, offset: offset, limit: limit, config: config)
            }
        } else {
            (rows, hasMore) = try await searchGateway(request, page: page, offset: offset, limit: limit, config: config)
        }

        try gateway.requireCurrentRouting(config)
        var result = MusicSearchResults()
        switch request.scope {
        case .tracks: result.tracks = unique(rows.compactMap { SearchMappers.track($0, source: source) })
        case .playlists: result.playlists = unique(rows.compactMap { SearchMappers.collection($0, source: source, artist: false) })
        case .artists: result.artists = unique(rows.compactMap { SearchMappers.collection($0, source: source, artist: true) })
        }
        guard rows.isEmpty || !result.isEmpty else { throw APIError.invalidResponse }
        return .init(results: result, nextOffset: hasMore && !rows.isEmpty ? offset + limit : nil)
    }

    func collectionTracks(_ reference: MusicCollectionReference, offset: Int) async throws -> CatalogTrackPage {
        guard let key = SearchCollectionKey(reference), SearchMappers.validCollectionID(key.id, source: key.source, artist: key.artist),
              (0...100_000).contains(offset) else { throw APIError.invalidRequest }
        let config = try await gateway.configuration()
        guard let option = options(config).first(where: { $0.source.service == key.source && $0.scopes.contains(key.artist ? .artists : .playlists) }) else {
            throw PlaybackLinkError.unavailableSource
        }
        if !key.artist, [.kg, .wy].contains(key.source) {
            return try await publicPlaylists.tracks(source: key.source, id: key.id, offset: offset)
        }
        let page = offset / pageSize + 1
        let useDirect = config.apiRouteMode == .direct && [.kg, .wy, .qq].contains(key.source)
        let (rows, total, hasMore): ([SearchPayload], Int?, Bool)
        switch key.source {
        case .kg:
            let data = useDirect
                ? try await native.kgArtistSongs(artistID: key.id, page: page, limit: pageSize)
                : try await get(.kg, "artist/audios/new", ["id": key.id, "page": String(page), "pagesize": String(pageSize), "sort": "hot"], config).kgData()
            guard let list = data.array("songs", "info") else { throw APIError.invalidResponse }
            rows = list
            total = data.count("total", "count")
            hasMore = more(rows, offset, total: total)
        case .wy:
            let data: SearchPayload
            if useDirect {
                data = try await native.wyArtistSongs(artistID: key.id, offset: offset, limit: pageSize)
            } else {
                let raw = try await get(.wy, "artist/songs", ["id": key.id, "offset": String(offset), "limit": String(pageSize), "order": "hot"], config)
                guard raw["code"].integer == 200 else { throw APIError.invalidResponse }
                data = raw
            }
            rows = try items(data, "songs")
            total = data.count("total")
            hasMore = data["more"].flag ?? more(rows, offset, total: total)
        case .qq:
            if useDirect {
                let result = key.artist
                    ? try await qqNative.artistSongs(singerMid: key.id, page: page, limit: pageSize)
                    : try await qqNative.playlistTracks(id: key.id, page: page, limit: pageSize)
                rows = result.rows
                total = result.total
                hasMore = result.hasMore
            } else {
                let path = key.artist ? "qq/singer/\(key.id)/songs" : "qq/songlist/\(key.id)/detail"
                var params = ["page": String(page), "num": String(pageSize)]
                if key.artist { params["order"] = "1" }
                let data = try await get(.qq, path, params, config).checkedData()
                rows = try items(data, key.artist ? "song_list" : "songs")
                total = data.count("total", "total_num")
                hasMore = data["hasmore"].flag ?? data["has_more"].flag ?? more(rows, offset, total: total)
            }
        default:
            guard !key.artist, offset == 0 else { throw APIError.invalidRequest }
            let data = try await get(key.source, "api/v1/lib/playlist/tracks", ["platform": key.source.rawValue, "id": key.id], config).checkedData(requireSuccess: true, emptyListAllowed: true)
            guard let list = data.items else { throw APIError.invalidResponse }
            rows = list; total = rows.count; hasMore = false
        }
        try gateway.requireCurrentRouting(config)
        let tracks = unique(rows.compactMap { SearchMappers.track($0, source: option.source) })
        guard rows.isEmpty || !tracks.isEmpty else { throw APIError.invalidResponse }
        return .init(tracks: tracks, total: total, nextOffset: hasMore && !rows.isEmpty ? offset + pageSize : nil)
    }

    // MARK: - 直连与网关分支

    private func searchDirect(_ request: SearchRequest, page: Int, offset: Int, limit: Int) async throws -> ([SearchPayload], Bool) {
        let keyword = request.keyword
        switch request.source {
        case .kugou, .kugouLite:
            let profile: KGProtocolProfile = request.source == .kugouLite ? .kl : .kg
            let data: SearchPayload
            switch request.scope {
            case .tracks: data = try await native.kgSearchSongs(keyword: keyword, page: page, limit: limit, profile: profile)
            case .playlists: data = try await native.kgSearchPlaylists(keyword: keyword, page: page, limit: limit)
            case .artists: data = try await native.kgSearchArtists(keyword: keyword, page: page, limit: limit)
            }
            let rows = try items(data, "lists")
            return (rows, more(rows, offset, total: data.count("total")))
        case .netease:
            let type = request.scope == .tracks ? 1 : (request.scope == .playlists ? 1000 : 100)
            let data = try await native.wyCloudSearch(keyword: keyword, type: type, offset: offset, limit: limit)
            let key = request.scope == .tracks ? "songs" : (request.scope == .playlists ? "playlists" : "artists")
            let totalKey = request.scope == .tracks ? "songCount" : (request.scope == .playlists ? "playlistCount" : "artistCount")
            let rows = try items(data, key, emptyIfTotal: data.count(totalKey))
            return (rows, more(rows, offset, total: data.count(totalKey)))
        case .qq:
            let result: QQSearchListPage
            switch request.scope {
            case .tracks: result = try await qqNative.searchSongs(keyword: keyword, page: page, limit: limit)
            case .playlists: result = try await qqNative.searchPlaylists(keyword: keyword, page: page, limit: limit)
            case .artists: result = try await qqNative.searchArtists(keyword: keyword, page: page, limit: limit)
            }
            return (result.rows, result.hasMore)
        default:
            throw APIError.invalidRequest
        }
    }

    private func searchGateway(
        _ request: SearchRequest,
        page: Int,
        offset: Int,
        limit: Int,
        config: GatewayBootstrap
    ) async throws -> ([SearchPayload], Bool) {
        let keyword = request.keyword
        let source = request.source
        switch source {
        case .kugou, .kugouLite:
            let type = request.scope == .tracks ? "song" : (request.scope == .playlists ? "special" : "author")
            let data = try await get(source.service, "search", ["keywords": keyword, "page": String(page), "pagesize": String(limit), "type": type], config).kgData()
            let rows = try items(data, "lists")
            return (rows, more(rows, offset, total: data.count("total")))
        case .netease:
            let type = request.scope == .tracks ? "1" : (request.scope == .playlists ? "1000" : "100")
            let data = try await get(.wy, "cloudSearch", ["keywords": keyword, "offset": String(offset), "limit": String(limit), "type": type], config).wyResult()
            let key = request.scope == .tracks ? "songs" : (request.scope == .playlists ? "playlists" : "artists")
            let totalKey = request.scope == .tracks ? "songCount" : (request.scope == .playlists ? "playlistCount" : "artistCount")
            let rows = try items(data, key, emptyIfTotal: data.count(totalKey))
            return (rows, more(rows, offset, total: data.count(totalKey)))
        case .qq:
            let type = request.scope == .tracks ? "0" : (request.scope == .playlists ? "3" : "1")
            let data = try await get(.qq, "qq/search/search_by_type", ["keyword": keyword, "search_type": type, "page": String(page), "num": String(limit), "highlight": "false"], config).checkedData()
            let key = request.scope == .tracks ? "song" : (request.scope == .playlists ? "songlist" : "singer")
            let rows = try items(data, key, emptyIfTotal: data.count("total_num"))
            let hasMore = data.count("nextpage").map { $0 > page } == true || more(rows, offset, total: data.count("total_num"))
            return (rows, hasMore)
        case .kuwo:
            let data: SearchPayload = try await system.request(.get, path: "/api/music/v2/kw/song/search", query: queryItems(["keywords": keyword, "offset": String(offset), "limit": String(limit)]))
            guard data["offset"].integer == offset, let flag = data["hasMore"].flag else { throw APIError.invalidResponse }
            let rows = try items(data, "list")
            return (rows, flag)
        default:
            let path = request.scope == .playlists ? "api/v1/lib/playlist/search" : "api/v1/lib/song/search"
            let data = try await get(source.service, path, ["platform": source.service.rawValue, "keyword": keyword, "page": String(page), "limit": String(limit)], config).checkedData(requireSuccess: true, emptyListAllowed: true)
            guard let result = data.items else { throw APIError.invalidResponse }
            return (result, !result.isEmpty)
        }
    }

    private static func canFallbackToGateway(_ error: Error) -> Bool {
        if let apiError = error as? APIError {
            switch apiError {
            case .network:
                return true
            case .server(let status, _, _, _, _):
                return status == 408 || (500...599).contains(status)
            default:
                return false
            }
        }
        return false
    }

    // MARK: - 辅助方法

    private func permits(_ source: MusicSource, _ capability: String, _ config: GatewayBootstrap) -> Bool {
        config.supports(source: source.rawValue, capability: capability)
    }

    private func permitsPlaylist(_ source: MusicSource, _ config: GatewayBootstrap) -> Bool {
        if source == .kg || source == .wy { return permits(source, "playlist", config) }
        return permits(source, "playlistSearch", config) && permits(source, "playlistTracks", config)
    }

    private func get(_ source: MusicSource, _ path: String, _ params: [String: String], _ config: GatewayBootstrap) async throws -> SearchPayload {
        try await gateway.get(source: source, path: path, query: queryItems(params), snapshot: config)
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

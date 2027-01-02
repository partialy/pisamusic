import Foundation

enum HomePlaylistSource: String, Hashable {
    case wy
    case kg

    var referencePrefix: String { "home-\(rawValue):" }

    static func parse(_ reference: MusicCollectionReference) -> (source: HomePlaylistSource, id: String)? {
        guard case .playlist(let key) = reference else { return nil }
        for source in [HomePlaylistSource.wy, .kg] where key.hasPrefix(source.referencePrefix) {
            let id = String(key.dropFirst(source.referencePrefix.count))
            return id.isEmpty ? nil : (source, id)
        }
        return nil
    }
}

struct HomeTrackPage {
    let tracks: [TrackSummary]
    let total: Int?
    let nextOffset: Int?
}

struct HomeTopCardSection: Identifiable, Hashable {
    let cardID: Int
    var title: String = ""
    var tracks: [TrackSummary] = []
    var isLoading = false
    var isLoaded = false

    var id: Int { cardID }
}

protocol HomeCatalogLoading {
    func recommendedTracks() async throws -> [TrackSummary]
    func recommendedPlaylists() async throws -> [MusicCollectionSummary]
    func topCardSection(cardID: Int) async throws -> HomeTopCardSection?
    func playlistTracks(source: HomePlaylistSource, id: String, offset: Int) async throws -> HomeTrackPage
    func cloudTracks(offset: Int) async throws -> HomeTrackPage
}

/// 首页数据仓库：
/// - 遵循服务端 `musicSources.apiRouteMode`（默认 `direct` 直连官方 HTTPS，`proxy` 回退自有网关）。
/// - 直连与网关回退共用同一套强类型 DTO（`NativeMusicDTOs`）及映射函数。
/// - 酷狗 `everyday/recommend` 与 `top/card?card_id=6` 沿用自有酷狗网关，单源失败不阻塞其余推荐。
final class HomeCatalogRepository: HomeCatalogLoading {
    private let system: SystemAPIClient
    private let gateway: MusicGatewayClient
    private let native: NativeMusicClient
    private let pageSize = 50
    private var wyPlaylistTrackIDs: [String: [Int64]] = [:]
    private var wyPlaylistOrder: [String] = []

    init(system: SystemAPIClient, gateway: MusicGatewayClient, native: NativeMusicClient) {
        self.system = system
        self.gateway = gateway
        self.native = native
    }

    func recommendedTracks() async throws -> [TrackSummary] {
        let config = try await gateway.configuration()
        let canKG = config.supports(source: "kg", capability: "play")
        let canWY = config.supports(source: "wy", capability: "play")
        guard canKG || canWY else { return [] }

        async let kgOutcome: Result<[TrackSummary], Error>? = canKG ? fetchKGRecommendedTracks(config: config) : nil
        async let wyOutcome: Result<[TrackSummary], Error>? = canWY ? fetchWYRecommendedTracks(config: config) : nil
        let (kgResult, wyResult) = await (kgOutcome, wyOutcome)

        let kgTracks = (try? kgResult?.get()) ?? []
        let wyTracks = (try? wyResult?.get()) ?? []
        let merged = Array(unique(interleave(kgTracks, wyTracks)).prefix(30))
        if !merged.isEmpty { return merged }

        if let error = failure(from: kgResult) ?? failure(from: wyResult) {
            throw error
        }
        return []
    }

    func recommendedPlaylists() async throws -> [MusicCollectionSummary] {
        let config = try await gateway.configuration()
        let canKG = config.supports(source: "kg", capability: "playlist")
        let canWY = config.supports(source: "wy", capability: "playlist")
        guard canKG || canWY else { return [] }

        async let kgOutcome: Result<[MusicCollectionSummary], Error>? = canKG ? fetchKGRecommendedPlaylists(config: config) : nil
        async let wyOutcome: Result<[MusicCollectionSummary], Error>? = canWY ? fetchWYRecommendedPlaylists(config: config) : nil
        let (kgResult, wyResult) = await (kgOutcome, wyOutcome)

        let kgPlaylists = (try? kgResult?.get()) ?? []
        let wyPlaylists = (try? wyResult?.get()) ?? []
        let merged = unique(interleave(kgPlaylists, wyPlaylists))
        if !merged.isEmpty { return merged }

        if let error = failure(from: kgResult) ?? failure(from: wyResult) {
            throw error
        }
        return []
    }

    func topCardSection(cardID: Int) async throws -> HomeTopCardSection? {
        guard (3...6).contains(cardID) else { throw APIError.invalidRequest }
        let config = try await gateway.configuration()
        guard config.supports(source: "kg", capability: "play") else { return nil }

        let data: KGTopCardDataDTO
        if (3...5).contains(cardID), config.apiRouteMode == .direct {
            data = try await native.kgTopCard(cardID: cardID)
        } else {
            let envelope: KGEnvelope<KGTopCardDataDTO> = try await kgGateway("top/card", capability: "play", query: [
                .init(name: "card_id", value: String(cardID)),
            ], config: config)
            guard envelope.isSuccess, let value = envelope.data else { throw APIError.invalidResponse }
            data = value
        }
        guard let rows = data.songList,
              let title = data.recDesc?.trimmingCharacters(in: .whitespacesAndNewlines),
              !title.isEmpty else { return nil }
        let tracks = Array(unique(rows.compactMap(mapKGSongCardTrack)).prefix(30))
        guard !tracks.isEmpty else { return nil }
        return HomeTopCardSection(cardID: cardID, title: title, tracks: tracks, isLoading: false, isLoaded: true)
    }

    func playlistTracks(source: HomePlaylistSource, id: String, offset: Int) async throws -> HomeTrackPage {
        guard offset >= 0 else { throw APIError.invalidRequest }
        let config = try await gateway.configuration()
        switch source {
        case .wy:
            return try await wyPlaylistTracks(id: id, offset: offset, config: config)
        case .kg:
            return try await kgPlaylistTracks(id: id, offset: offset, config: config)
        }
    }

    func cloudTracks(offset: Int) async throws -> HomeTrackPage {
        let response: CloudTracksResponse = try await system.request(.get, path: "/api/cloud-music/v2/search", query: [
            .init(name: "offset", value: String(offset)), .init(name: "limit", value: String(pageSize)),
        ])
        guard response.offset == offset, response.total >= 0, response.list.count <= pageSize,
              !response.hasMore || !response.list.isEmpty else { throw APIError.invalidResponse }
        return .init(
            tracks: unique(response.list.compactMap(\.track)), total: response.total,
            nextOffset: response.hasMore ? offset + response.list.count : nil)
    }

    // MARK: - 推荐源拉取

    private func fetchKGRecommendedTracks(config: GatewayBootstrap) async -> Result<[TrackSummary], Error> {
        do {
            let envelope: KGEnvelope<KGRecommendSongsDataDTO> = try await kgGateway(
                "everyday/recommend", capability: "play", query: [], config: config
            )
            guard envelope.isSuccess, let rows = envelope.data?.songList else {
                throw APIError.invalidResponse
            }
            return .success(unique(rows.compactMap(mapKGSongCardTrack)))
        } catch {
            return .failure(error)
        }
    }

    private func fetchWYRecommendedTracks(config: GatewayBootstrap) async -> Result<[TrackSummary], Error> {
        do {
            let rows: [WYPersonalizedNewSongDTO]
            if config.apiRouteMode == .direct {
                rows = try await native.wyRecommendedNewSongs(limit: 18)
            } else {
                let envelope: WYResultEnvelope<[WYPersonalizedNewSongDTO]> = try await wyGateway(
                    "personalized/newsong", capability: "play",
                    query: [.init(name: "limit", value: "18")], config: config
                )
                guard envelope.code == 200, let result = envelope.result else {
                    throw APIError.invalidResponse
                }
                rows = result
            }
            return .success(unique(rows.compactMap(mapWYRecommendedSong)))
        } catch {
            return .failure(error)
        }
    }

    private func fetchKGRecommendedPlaylists(config: GatewayBootstrap) async -> Result<[MusicCollectionSummary], Error> {
        do {
            let rows: [KGSpecialPlaylistDTO]
            if config.apiRouteMode == .direct {
                rows = try await native.kgRecommendedPlaylists(categoryID: 0, page: 1, pageSize: 30)
            } else {
                let envelope: KGEnvelope<KGTopPlaylistDataDTO> = try await kgGateway(
                    "top/playlist", capability: "playlist", query: [
                        .init(name: "category_id", value: "0"),
                        .init(name: "withsong", value: "0"),
                        .init(name: "page", value: "1"),
                    ], config: config
                )
                guard envelope.isSuccess, let list = envelope.data?.specialList else {
                    throw APIError.invalidResponse
                }
                rows = list
            }
            return .success(unique(rows.compactMap(mapKGPlaylistSummary)))
        } catch {
            return .failure(error)
        }
    }

    private func fetchWYRecommendedPlaylists(config: GatewayBootstrap) async -> Result<[MusicCollectionSummary], Error> {
        do {
            let rows: [WYPersonalizedPlaylistDTO]
            if config.apiRouteMode == .direct {
                rows = try await native.wyRecommendedPlaylists(limit: 18)
            } else {
                let envelope: WYResultEnvelope<[WYPersonalizedPlaylistDTO]> = try await wyGateway(
                    "personalized", capability: "playlist",
                    query: [.init(name: "limit", value: "18")], config: config
                )
                guard envelope.code == 200, let result = envelope.result else {
                    throw APIError.invalidResponse
                }
                rows = result
            }
            return .success(unique(rows.compactMap(mapWYPlaylistSummary)))
        } catch {
            return .failure(error)
        }
    }

    // MARK: - 歌单曲目分页

    private func wyPlaylistTracks(id: String, offset: Int, config: GatewayBootstrap) async throws -> HomeTrackPage {
        guard NativeMusicCrypto.isASCIIUnsignedInt(id) else { throw APIError.invalidRequest }
        if config.apiRouteMode == .direct {
            let ids: [Int64]
            if offset == 0 || wyPlaylistTrackIDs[id] == nil {
                let parsed = try await native.wyPlaylistDetail(id: id)
                cacheWYTrackIDs(parsed, for: id)
                ids = parsed
            } else {
                ids = wyPlaylistTrackIDs[id] ?? []
            }
            guard offset < ids.count else {
                return .init(tracks: [], total: ids.count, nextOffset: nil)
            }
            let end = min(offset + pageSize, ids.count)
            let slice = Array(ids[offset..<end])
            let songs = try await native.wySongDetails(ids: slice)
            var mappedByID: [Int64: TrackSummary] = [:]
            mappedByID.reserveCapacity(songs.count)
            for song in songs {
                if let rawID = song.id?.positiveInt64, let track = mapWYSong(song) {
                    mappedByID[rawID] = track
                }
            }
            let ordered = unique(slice.compactMap { mappedByID[$0] })
            return .init(tracks: ordered, total: ids.count, nextOffset: end < ids.count ? end : nil)
        }

        let response: WYSongListResponse = try await wyGateway(
            "playlist/track/all", capability: "playlist", query: [
                .init(name: "id", value: id),
                .init(name: "offset", value: String(offset)),
                .init(name: "limit", value: String(pageSize)),
            ], config: config
        )
        guard response.code == 200, let songs = response.songs else {
            throw APIError.invalidResponse
        }
        return .init(
            tracks: unique(songs.compactMap { mapWYSong($0) }),
            total: nil,
            nextOffset: songs.count == pageSize ? offset + songs.count : nil
        )
    }

    private func kgPlaylistTracks(id: String, offset: Int, config: GatewayBootstrap) async throws -> HomeTrackPage {
        guard NativeMusicCrypto.isValidKGCollectionID(id) else {
            throw APIError.invalidRequest
        }
        let data: KGPlaylistTrackAllDataDTO
        if config.apiRouteMode == .direct {
            data = try await native.kgPlaylistTracks(id: id, offset: offset, pageSize: pageSize, verifyPublic: offset == 0)
        } else {
            let page = offset / pageSize + 1
            let envelope: KGEnvelope<KGPlaylistTrackAllDataDTO> = try await kgGateway(
                "playlist/track/all", capability: "playlist", query: [
                    .init(name: "id", value: id),
                    .init(name: "page", value: String(page)),
                    .init(name: "pagesize", value: String(pageSize)),
                ], config: config
            )
            guard envelope.isSuccess, let value = envelope.data else {
                throw APIError.invalidResponse
            }
            data = value
        }
        guard let rows = data.rows else { throw APIError.invalidResponse }
        let total = data.count?.value ?? data.total?.value
        let hasMore: Bool
        if let total, total >= 0 {
            hasMore = offset + rows.count < total && !rows.isEmpty
        } else {
            hasMore = rows.count >= pageSize
        }
        return .init(
            tracks: unique(rows.compactMap(mapKGPlaylistTrack)),
            total: total,
            nextOffset: hasMore ? offset + rows.count : nil
        )
    }

    private func cacheWYTrackIDs(_ ids: [Int64], for id: String) {
        wyPlaylistTrackIDs[id] = ids
        wyPlaylistOrder.removeAll { $0 == id }
        wyPlaylistOrder.append(id)
        if wyPlaylistOrder.count > 16, let evicted = wyPlaylistOrder.first {
            wyPlaylistOrder.removeFirst()
            wyPlaylistTrackIDs.removeValue(forKey: evicted)
        }
    }

    // MARK: - 网关回退

    private func wyGateway<Value: Decodable>(
        _ path: String, capability: String, query: [URLQueryItem], config: GatewayBootstrap
    ) async throws -> Value {
        try await requestGateway(source: "wy", endpointKey: "wyBaseUrl", path: path, capability: capability, query: query, config: config)
    }

    private func kgGateway<Value: Decodable>(
        _ path: String, capability: String, query: [URLQueryItem], config: GatewayBootstrap
    ) async throws -> Value {
        try await requestGateway(source: "kg", endpointKey: "kgBaseUrl", path: path, capability: capability, query: query, config: config)
    }

    private func requestGateway<Value: Decodable>(
        source: String,
        endpointKey: String,
        path: String,
        capability: String,
        query: [URLQueryItem],
        config: GatewayBootstrap
    ) async throws -> Value {
        guard config.supports(source: source, capability: capability) else {
            throw PlaybackLinkError.unavailableSource
        }
        guard let base = config.endpoint(endpointKey),
              var components = URLComponents(url: base.appendingPathComponent(path), resolvingAgainstBaseURL: false) else {
            throw APIError.invalidRequest
        }
        components.queryItems = query.isEmpty ? nil : query
        guard let target = components.url else { throw APIError.invalidRequest }
        return try await gateway.request(.get, url: target, snapshot: config)
    }

    // MARK: - DTO 映射（封面 `//` 归一化交由 ArtworkReference 统一处理）

    private func mapWYPlaylistSummary(_ row: WYPersonalizedPlaylistDTO) -> MusicCollectionSummary? {
        guard let id = row.id?.positiveDecimalString,
              let title = nonEmpty(row.name) else { return nil }
        let artwork = ArtworkReference(raw: row.picUrl, source: "wy")
        let count = max(0, row.trackCount?.value ?? 0)
        return .init(
            reference: .playlist(HomePlaylistSource.wy.referencePrefix + id),
            title: title,
            subtitle: "\(count) 首",
            artwork: "DefaultPlaylistCover",
            trackCount: count,
            playCount: nonNegativeInt(row.playCount?.value),
            remoteArtworkURL: artwork.candidates(size: 480).first,
            artworkReference: artwork
        )
    }

    private func mapKGPlaylistSummary(_ row: KGSpecialPlaylistDTO) -> MusicCollectionSummary? {
        guard let id = row.globalCollectionId?.nonEmpty,
              NativeMusicCrypto.isValidKGCollectionID(id),
              let title = nonEmpty(row.specialname) ?? nonEmpty(row.show) else { return nil }
        let rawCover = nonEmpty(row.flexibleCover) ?? nonEmpty(row.imgurl) ?? nonEmpty(row.pic)
        let artwork = ArtworkReference(raw: rawCover, source: "kg")
        let rawCount = (row.playCount?.value ?? 0) > 0 ? row.playCount?.value : row.collectcount?.value
        return .init(
            reference: .playlist(HomePlaylistSource.kg.referencePrefix + id),
            title: title,
            subtitle: nonEmpty(row.intro) ?? "酷狗精选歌单",
            artwork: "DefaultPlaylistCover",
            trackCount: max(0, row.songCount?.value ?? 0),
            playCount: nonNegativeInt(rawCount),
            remoteArtworkURL: artwork.candidates(size: 480).first,
            artworkReference: artwork
        )
    }

    private func mapWYRecommendedSong(_ row: WYPersonalizedNewSongDTO) -> TrackSummary? {
        let fallbackID = row.id?.positiveDecimalString
        let fallbackName = nonEmpty(row.name)
        let fallbackCover = nonEmpty(row.picUrl)
        if let nested = row.song,
           let track = mapWYSong(nested, fallbackID: fallbackID, fallbackName: fallbackName, fallbackCover: fallbackCover) {
            return track
        }
        guard let id = fallbackID, let title = fallbackName else { return nil }
        return TrackSummary.catalogTrack(
            source: "wy", id: id, name: title, singer: "", album: "",
            cover: fallbackCover, duration: 0
        )
    }

    private func mapWYSong(
        _ row: WYSongDTO,
        fallbackID: String? = nil,
        fallbackName: String? = nil,
        fallbackCover: String? = nil
    ) -> TrackSummary? {
        guard let id = row.id?.positiveDecimalString ?? fallbackID,
              let title = nonEmpty(row.name) ?? fallbackName else { return nil }
        let album = row.al ?? row.album
        let artists = (row.ar ?? row.artists ?? []).compactMap { nonEmpty($0.name) }.joined(separator: "、")
        let cover = nonEmpty(album?.picUrl) ?? fallbackCover
        let durationMs = row.dt?.value ?? row.duration?.value ?? 0
        return TrackSummary.catalogTrack(
            source: "wy", id: id, name: title, singer: artists, album: nonEmpty(album?.name) ?? "",
            cover: cover, duration: durationMs / 1000
        )
    }

    /// 映射酷狗 `everyday/recommend` 与 `top/card` 曲目（`time_length` 单位为秒，禁止除以 1000）。
    private func mapKGSongCardTrack(_ row: KGRecommendSongDTO) -> TrackSummary? {
        guard let hash = nonEmpty(row.hash),
              NativeMusicCrypto.isHex32(hash),
              let title = nonEmpty(row.songname) else { return nil }
        let mixID = row.mixsongid?.nonEmpty
        let extra = mixID.map { ["album_audio_id": $0] }
        return TrackSummary.catalogTrack(
            source: "kg", id: hash, name: title,
            singer: nonEmpty(row.authorName) ?? "",
            album: nonEmpty(row.albumName) ?? "",
            cover: nonEmpty(row.sizableCover),
            duration: max(0, row.timeLength?.value ?? 0),
            urlParam: mixID, extra: extra
        )
    }

    /// 映射酷狗歌单曲目（对齐 Android `KgPlaylistTrackRow.toSongInfoOrNull`；`timelen` 单位为毫秒，需除以 1000）。
    private func mapKGPlaylistTrack(_ row: KGPlaylistTrackRowDTO) -> TrackSummary? {
        guard let hash = nonEmpty(row.hash),
              NativeMusicCrypto.isHex32(hash),
              let rawName = nonEmpty(row.name) else { return nil }
        let fromSingers = (row.singerinfo ?? []).compactMap { nonEmpty($0.name) }
        let artist: String
        let title: String
        if !fromSingers.isEmpty {
            artist = fromSingers.joined(separator: "、")
            if let range = rawName.range(of: " - ") {
                let suffix = rawName[range.upperBound...].trimmingCharacters(in: .whitespacesAndNewlines)
                title = suffix.isEmpty ? rawName : suffix
            } else {
                title = rawName
            }
        } else if let range = rawName.range(of: " - ") {
            artist = rawName[..<range.lowerBound].trimmingCharacters(in: .whitespacesAndNewlines)
            let suffix = rawName[range.upperBound...].trimmingCharacters(in: .whitespacesAndNewlines)
            title = suffix.isEmpty ? rawName : suffix
        } else {
            artist = ""
            title = rawName
        }
        let mixID = row.mixsongid?.positiveDecimalString
        let albumID = row.albumId?.nonEmpty
        var extra: [String: String] = [:]
        if let albumID { extra["album_id"] = albumID }
        if let mixID { extra["album_audio_id"] = mixID }
        return TrackSummary.catalogTrack(
            source: "kg", id: hash, name: title, singer: artist,
            album: nonEmpty(row.albuminfo?.name) ?? "",
            cover: nonEmpty(row.cover),
            duration: max(0, (row.timelen?.value ?? 0) / 1000),
            urlParam: mixID, extra: extra.isEmpty ? nil : extra
        )
    }

    // MARK: - 辅助方法

    private func nonEmpty(_ value: String?) -> String? {
        guard let value else { return nil }
        let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : trimmed
    }

    private func nonNegativeInt(_ value: Double?) -> Int? {
        guard let value, value.isFinite else { return nil }
        return Int(exactly: max(0, value).rounded(.down))
    }

    private func failure<T>(from result: Result<T, Error>?) -> Error? {
        if case .failure(let error)? = result { return error }
        return nil
    }

    private func interleave<Item>(_ primary: [Item], _ secondary: [Item]) -> [Item] {
        if primary.isEmpty { return secondary }
        if secondary.isEmpty { return primary }
        var merged: [Item] = []
        merged.reserveCapacity(primary.count + secondary.count)
        let count = max(primary.count, secondary.count)
        for index in 0..<count {
            if index < primary.count { merged.append(primary[index]) }
            if index < secondary.count { merged.append(secondary[index]) }
        }
        return merged
    }

    private func unique<Item: Identifiable>(_ items: [Item]) -> [Item] {
        var seen = Set<Item.ID>()
        return items.filter { seen.insert($0.id).inserted }
    }
}

private struct CloudTracksResponse: Decodable {
    let list: [CloudTrack]
    let total: Int
    let offset: Int
    let hasMore: Bool
}

private struct CloudTrack: Decodable {
    struct Cover: Decodable { let url: String? }
    let uuid: String
    let title: String
    let artist: String?
    let album: String?
    let durationMs: Double?
    let cover: Cover?
    let playable: Bool

    var track: TrackSummary? {
        guard UUID(uuidString: uuid) != nil, !title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            return nil
        }
        return TrackSummary.catalogTrack(
            source: "cloud", id: uuid, name: title, singer: artist ?? "", album: album ?? "",
            cover: cover?.url, duration: (durationMs ?? 0) / 1000, playable: playable
        )
    }
}

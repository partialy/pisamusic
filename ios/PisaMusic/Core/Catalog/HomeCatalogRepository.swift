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
    func playlistTracks(source: HomePlaylistSource, id: String, offset: Int) async throws -> CatalogTrackPage
    func cloudTracks(offset: Int) async throws -> CatalogTrackPage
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
    private let publicPlaylists: PublicPlaylistRepository

    init(system: SystemAPIClient, gateway: MusicGatewayClient, native: NativeMusicClient, publicPlaylists: PublicPlaylistRepository) {
        self.system = system
        self.gateway = gateway
        self.native = native
        self.publicPlaylists = publicPlaylists
    }

    func recommendedTracks() async throws -> [TrackSummary] {
        let config = try await gateway.configuration()
        let canKG = config.supports(source: "kg", capability: "play")
        let canWY = config.supports(source: "wy", capability: "play")
        guard canKG || canWY else { return [] }

        async let kgOutcome: Result<[TrackSummary], Error>? = canKG ? fetchKGRecommendedTracks(config: config) : nil
        async let wyOutcome: Result<[TrackSummary], Error>? = canWY ? fetchWYRecommendedTracks(config: config) : nil
        let (kgResult, wyResult) = await (kgOutcome, wyOutcome)
        try gateway.requireCurrentRouting(config)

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
        try gateway.requireCurrentRouting(config)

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
        try gateway.requireCurrentRouting(config)
        guard let rows = data.songList,
              let title = data.recDesc?.trimmingCharacters(in: .whitespacesAndNewlines),
              !title.isEmpty else { return nil }
        let tracks = Array(unique(rows.compactMap(mapKGSongCardTrack)).prefix(30))
        guard !tracks.isEmpty else { return nil }
        return HomeTopCardSection(cardID: cardID, title: title, tracks: tracks, isLoading: false, isLoaded: true)
    }

    func playlistTracks(source: HomePlaylistSource, id: String, offset: Int) async throws -> CatalogTrackPage {
        try await publicPlaylists.tracks(source: source == .kg ? .kg : .wy, id: id, offset: offset)
    }

    func cloudTracks(offset: Int) async throws -> CatalogTrackPage {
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

    // MARK: - 网关回退

    private func wyGateway<Value: Decodable & Sendable>(
        _ path: String, capability: String, query: [URLQueryItem], config: GatewayBootstrap
    ) async throws -> Value {
        guard config.supports(source: "wy", capability: capability) else { throw PlaybackLinkError.unavailableSource }
        return try await gateway.get(source: .wy, path: path, query: query, snapshot: config)
    }

    private func kgGateway<Value: Decodable & Sendable>(
        _ path: String, capability: String, query: [URLQueryItem], config: GatewayBootstrap
    ) async throws -> Value {
        guard config.supports(source: "kg", capability: capability) else { throw PlaybackLinkError.unavailableSource }
        return try await gateway.get(source: .kg, path: path, query: query, snapshot: config)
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
           let track = CatalogSongMapper.wy(nested, fallbackID: fallbackID, fallbackName: fallbackName, fallbackCover: fallbackCover) {
            return track
        }
        guard let id = fallbackID, let title = fallbackName else { return nil }
        return TrackSummary.catalogTrack(
            source: "wy", id: id, name: title, singer: "", album: "",
            cover: fallbackCover, duration: 0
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

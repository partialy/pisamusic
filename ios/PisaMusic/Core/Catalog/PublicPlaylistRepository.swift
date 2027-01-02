import Foundation

/// 首页和搜索进入同一公开歌单时，遵循同一配置、公开性校验、分批映射与分页规则。
final class PublicPlaylistRepository {
    private struct CachedIDs {
        let ids: [Int64]
        let expiresAt: Date
    }

    private let gateway: MusicGatewayClient
    private let native: NativeMusicClient
    private let pageSize = 50
    private var routing: CatalogRoutingKey?
    private var wyIDs: [String: CachedIDs] = [:]
    private var wyOrder: [String] = []
    private var kgProofs: [String: Date] = [:]

    init(gateway: MusicGatewayClient, native: NativeMusicClient) {
        self.gateway = gateway
        self.native = native
    }

    func tracks(source: MusicSource, id: String, offset: Int) async throws -> CatalogTrackPage {
        guard (0...100_000).contains(offset), [.kg, .wy].contains(source) else { throw APIError.invalidRequest }
        let config = try await gateway.configuration()
        guard config.supports(source: source.rawValue, capability: "playlist") else { throw PlaybackLinkError.unavailableSource }
        if routing != config.catalogRoutingKey {
            routing = config.catalogRoutingKey
            wyIDs.removeAll(); wyOrder.removeAll(); kgProofs.removeAll()
        }
        let result = try await (source == .wy ? wyTracks(id: id, offset: offset, config: config) : kgTracks(id: id, offset: offset, config: config))
        try gateway.requireCurrentRouting(config)
        return result
    }

    private func wyTracks(id: String, offset: Int, config: GatewayBootstrap) async throws -> CatalogTrackPage {
        guard NativeMusicCrypto.isASCIIUnsignedInt(id), let numeric = Int64(id), numeric > 0 else { throw APIError.invalidRequest }
        if config.apiRouteMode == .direct {
            let ids: [Int64]
            if offset > 0, let cached = wyIDs[id], cached.expiresAt > .now {
                ids = cached.ids
            } else {
                ids = try await native.wyPlaylistDetail(id: id)
                try gateway.requireCurrentRouting(config)
                cacheWYIDs(ids, id: id)
            }
            guard offset < ids.count else { return .init(tracks: [], total: ids.count, nextOffset: nil) }
            let end = min(offset + pageSize, ids.count)
            let slice = Array(ids[offset..<end])
            let rows = try await native.wySongDetails(ids: slice)
            var mappedByID: [Int64: TrackSummary] = [:]
            for song in rows {
                if let rawID = song.id?.positiveInt64, let track = CatalogSongMapper.wy(song) { mappedByID[rawID] = track }
            }
            return .init(tracks: unique(slice.compactMap { mappedByID[$0] }), total: ids.count, nextOffset: end < ids.count ? end : nil)
        }
        let response: WYSongListResponse = try await gateway.get(source: .wy, path: "playlist/track/all", query: [
            .init(name: "id", value: id), .init(name: "offset", value: String(offset)), .init(name: "limit", value: String(pageSize)),
        ], snapshot: config)
        guard response.code == 200, let songs = response.songs, songs.count <= pageSize else { throw APIError.invalidResponse }
        return .init(tracks: unique(songs.compactMap { CatalogSongMapper.wy($0) }), total: nil,
                     nextOffset: songs.count == pageSize ? offset + songs.count : nil)
    }

    private func kgTracks(id: String, offset: Int, config: GatewayBootstrap) async throws -> CatalogTrackPage {
        guard NativeMusicCrypto.isValidKGCollectionID(id) else { throw APIError.invalidRequest }
        let data: KGPlaylistTrackAllDataDTO
        let direct = config.apiRouteMode == .direct
        if direct {
            let verify = offset == 0 || (kgProofs[id] ?? .distantPast) <= .now
            do {
                data = try await native.kgPlaylistTracks(id: id, offset: offset, pageSize: pageSize, verifyPublic: verify)
            } catch {
                kgProofs.removeValue(forKey: id)
                throw error
            }
            try gateway.requireCurrentRouting(config)
            if verify {
                kgProofs = kgProofs.filter { $0.value > .now }
                if kgProofs.count >= 64, let oldest = kgProofs.min(by: { $0.value < $1.value })?.key { kgProofs.removeValue(forKey: oldest) }
                kgProofs[id] = .now.addingTimeInterval(120)
            }
        } else {
            guard offset.isMultiple(of: pageSize) else { throw APIError.invalidRequest }
            let envelope: KGEnvelope<KGPlaylistTrackAllDataDTO> = try await gateway.get(source: .kg, path: "playlist/track/all", query: [
                .init(name: "id", value: id), .init(name: "page", value: String(offset / pageSize + 1)), .init(name: "pagesize", value: String(pageSize)),
            ], snapshot: config)
            guard envelope.isSuccess, let value = envelope.data else { throw APIError.invalidResponse }
            data = value
        }
        guard let rows = data.rows, rows.count <= pageSize,
              data.beginIndex.map({ $0.value == offset }) ?? true else { throw APIError.invalidResponse }
        let total = data.count?.value ?? data.total?.value
        let hasMore = total.map { $0 >= 0 ? offset + rows.count < $0 : rows.count >= pageSize } ?? (rows.count >= pageSize)
        return .init(tracks: unique(rows.compactMap(CatalogSongMapper.kgPlaylist)), total: total,
                     nextOffset: hasMore && !rows.isEmpty ? offset + (direct ? rows.count : pageSize) : nil)
    }

    private func cacheWYIDs(_ ids: [Int64], id: String) {
        wyIDs[id] = .init(ids: ids, expiresAt: .now.addingTimeInterval(600))
        wyOrder.removeAll { $0 == id }
        wyOrder.append(id)
        while wyOrder.count > 8 || wyIDs.values.reduce(0, { $0 + $1.ids.count }) > 200_000 {
            guard let oldest = wyOrder.first else { break }
            wyOrder.removeFirst(); wyIDs.removeValue(forKey: oldest)
        }
    }

    private func unique(_ tracks: [TrackSummary]) -> [TrackSummary] {
        var seen = Set<String>()
        return tracks.filter { seen.insert($0.id).inserted }
    }
}

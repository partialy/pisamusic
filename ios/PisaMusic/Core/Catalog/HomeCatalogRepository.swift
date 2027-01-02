import Foundation

struct HomeTrackPage {
    let tracks: [TrackSummary]
    let total: Int?
    let nextOffset: Int?
}

protocol HomeCatalogLoading {
    func recommendedTracks() async throws -> [TrackSummary]
    func recommendedPlaylists() async throws -> [MusicCollectionSummary]
    func playlistTracks(id: String, offset: Int) async throws -> HomeTrackPage
    func cloudTracks(offset: Int) async throws -> HomeTrackPage
}

/// 只访问启动配置下发的自有网关及当前构建环境的系统 API。
final class HomeCatalogRepository: HomeCatalogLoading {
    private let system: SystemAPIClient
    private let gateway: MusicGatewayClient
    private let pageSize = 50

    init(system: SystemAPIClient, gateway: MusicGatewayClient) {
        self.system = system
        self.gateway = gateway
    }

    func recommendedTracks() async throws -> [TrackSummary] {
        let response: RecommendationResponse<RecommendedSong> = try await wy(
            "personalized/newsong", capability: "play", query: [.init(name: "limit", value: "30")])
        guard response.code == 200, let result = response.result else { throw APIError.invalidResponse }
        return unique(result.compactMap(\.track))
    }

    func recommendedPlaylists() async throws -> [MusicCollectionSummary] {
        let response: RecommendationResponse<RecommendedPlaylist> = try await wy(
            "personalized", capability: "playlist", query: [.init(name: "limit", value: "30")])
        guard response.code == 200, let result = response.result else { throw APIError.invalidResponse }
        return unique(result.compactMap(\.summary))
    }

    func playlistTracks(id: String, offset: Int) async throws -> HomeTrackPage {
        guard !id.isEmpty, id.utf8.allSatisfy({ (48...57).contains($0) }) else { throw APIError.invalidRequest }
        let response: PlaylistTracksResponse = try await wy("playlist/track/all", capability: "playlist", query: [
            .init(name: "id", value: id), .init(name: "offset", value: String(offset)),
            .init(name: "limit", value: String(pageSize)),
        ])
        guard response.code == 200, let songs = response.songs else { throw APIError.invalidResponse }
        return .init(
            tracks: unique(songs.compactMap { $0.track() }), total: nil,
            nextOffset: songs.count == pageSize ? offset + songs.count : nil)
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

    private func wy<Value: Decodable>(_ path: String, capability: String, query: [URLQueryItem]) async throws -> Value {
        let config = try await gateway.configuration()
        if let source = config.musicSources?.sources?["wy"],
           source.enabled == false || source.capabilities?.contains(capability) == false {
            throw PlaybackLinkError.unavailableSource
        }
        guard let base = config.endpoint("wyBaseUrl"),
              var url = URLComponents(url: base.appendingPathComponent(path), resolvingAgainstBaseURL: false) else {
            throw APIError.invalidRequest
        }
        url.queryItems = query
        guard let target = url.url else { throw APIError.invalidRequest }
        return try await gateway.request(.get, url: target, snapshot: config)
    }

    private func unique<Item: Identifiable>(_ items: [Item]) -> [Item] {
        var seen = Set<Item.ID>()
        return items.filter { seen.insert($0.id).inserted }
    }
}

private struct NumericID: Decodable {
    let value: String

    init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()
        let id = (try? container.decode(Int64.self)) ?? (try? container.decode(String.self)).flatMap(Int64.init)
        value = id.flatMap { $0 > 0 ? String($0) : nil } ?? ""
    }
}

private struct RecommendationResponse<Item: Decodable>: Decodable {
    let code: Int
    let result: [Item]?
}

private struct RecommendedPlaylist: Decodable {
    let id: NumericID?
    let name: String?
    let picUrl: String?
    let trackCount: Int?
    let playCount: Double?

    var summary: MusicCollectionSummary? {
        guard let id = id?.value, !id.isEmpty, let title = name?.trimmingCharacters(in: .whitespacesAndNewlines),
              !title.isEmpty else { return nil }
        let artwork = ArtworkReference(raw: picUrl, source: "wy")
        let count = max(0, trackCount ?? 0)
        return .init(
            reference: .playlist("home-wy:\(id)"), title: title, subtitle: "\(count) 首",
            artwork: "DefaultPlaylistCover", trackCount: count,
            playCount: playCount.flatMap { Int(exactly: max(0, $0).rounded(.down)) },
            remoteArtworkURL: artwork.candidates(size: 480).first, artworkReference: artwork)
    }
}

private struct RecommendedSong: Decodable {
    let id: NumericID?
    let name: String?
    let picUrl: String?
    let song: WySong?

    var track: TrackSummary? {
        if let nested = song?.track(id: id?.value, name: name, cover: picUrl) { return nested }
        guard let id = id?.value, !id.isEmpty, let title = name?.trimmingCharacters(in: .whitespacesAndNewlines),
              !title.isEmpty else { return nil }
        return TrackSummary.catalogTrack(
            source: "wy", id: id, name: title, singer: "", album: "", cover: picUrl, duration: 0)
    }
}

private struct PlaylistTracksResponse: Decodable {
    let code: Int
    let songs: [WySong]?
}

private struct WySong: Decodable {
    struct Artist: Decodable { let name: String? }
    struct Album: Decodable {
        let name: String?
        let picUrl: String?
    }

    let id: NumericID?
    let name: String?
    let artists: [Artist]?
    let ar: [Artist]?
    let album: Album?
    let al: Album?
    let duration: Double?
    let dt: Double?

    func track(id fallbackID: String? = nil, name fallbackName: String? = nil, cover: String? = nil) -> TrackSummary? {
        guard let id = [id?.value, fallbackID].compactMap({ $0 }).first(where: { !$0.isEmpty }),
              let title = [name, fallbackName].compactMap({ $0?.trimmingCharacters(in: .whitespacesAndNewlines) })
                .first(where: { !$0.isEmpty }) else {
            return nil
        }
        let album = al ?? album
        let artists = (ar ?? artists ?? []).compactMap(\.name).joined(separator: "、")
        return TrackSummary.catalogTrack(
            source: "wy", id: id, name: title, singer: artists, album: album?.name ?? "",
            cover: [album?.picUrl, cover].compactMap({ $0 }).first(where: { !$0.isEmpty }),
            duration: (dt ?? duration ?? 0) / 1000)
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
            cover: cover?.url, duration: (durationMs ?? 0) / 1000, playable: playable)
    }
}

import Foundation

struct CloudMusicSummary: Decodable {
    let total: Int
    let latestUpdatedAt: Int64?
    let myContributions: Int
}

struct CloudMusicTrack: Decodable, Identifiable {
    struct Cover: Decodable { let source: String?; let url: String? }
    let uuid: String
    let title: String
    let artist: String?
    let album: String?
    let durationMs: Double?
    let format: String?
    let cover: Cover?
    let playable: Bool
    let status: String?
    let uploadState: String?
    let statusReason: String?
    let updatedAt: Int64?

    var id: String { uuid }
    var canEditSubmission: Bool { status == "rejected" || status == "pending_review" || (status == "temp" && uploadState == "ready") }
    var validID: Bool { UUID(uuidString: uuid) != nil }

    var track: TrackSummary? {
        guard validID, !title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
        var item = TrackSummary.catalogTrack(
            source: "cloud", id: uuid.lowercased(), name: title, singer: artist ?? "", album: album ?? "",
            cover: cover?.source == "default" ? nil : cover?.url, duration: (durationMs ?? 0) / 1000, playable: playable)
        item.qualityLabel = format?.uppercased() ?? ""
        return item
    }

    var statusTitle: String {
        switch status {
        case "temp": "草稿"
        case "pending_review": "待审核"
        case "active": "已通过"
        case "rejected": "未通过"
        case "disabled": "已下架"
        case "deleted": "已删除"
        default: "状态未知"
        }
    }
}

struct CloudMusicPage {
    let items: [CloudMusicTrack]
    let total: Int
    let nextOffset: Int?
}

final class CloudMusicRepository {
    let system: SystemAPIClient

    init(system: SystemAPIClient) { self.system = system }

    func summary(token: String?) async throws -> CloudMusicSummary {
        let value: CloudMusicSummary = try await system.request(.get, path: "/api/cloud-music/summary", credentials: .init(userToken: token))
        guard value.total >= 0, value.myContributions >= 0 else { throw APIError.invalidResponse }
        return value
    }

    func search(keyword: String = "", offset: Int = 0, limit: Int = 40) async throws -> CatalogTrackPage {
        let page = try await fetchPage(path: "/api/cloud-music/v2/search", offset: offset, limit: limit,
                                      query: [.init(name: "keyword", value: keyword)], token: nil)
        return .init(tracks: page.items.compactMap(\.track), total: page.total, nextOffset: page.nextOffset)
    }

    func history(token: String, offset: Int = 0) async throws -> CloudMusicPage {
        try await fetchPage(path: "/api/cloud-music/v2/submit/my-history", offset: offset, limit: 30, query: [], token: token)
    }

    private func fetchPage(path: String, offset: Int, limit: Int, query: [URLQueryItem], token: String?) async throws -> CloudMusicPage {
        guard offset >= 0, (1...100).contains(limit) else { throw APIError.invalidRequest }
        let response: WirePage = try await system.request(.get, path: path, query: query + [
            .init(name: "offset", value: String(offset)), .init(name: "limit", value: String(limit))
        ], credentials: .init(userToken: token))
        let (end, overflow) = offset.addingReportingOverflow(response.list.count)
        guard !overflow, response.offset == offset, response.total >= 0, response.list.count <= limit,
              !response.hasMore || (end > offset && end < response.total) else { throw APIError.invalidResponse }
        var ids = Set<String>()
        let items = response.list.filter { $0.validID && ids.insert($0.id.lowercased()).inserted }
        return .init(items: items, total: response.total, nextOffset: response.hasMore ? end : nil)
    }

    private struct WirePage: Decodable {
        let list: [CloudMusicTrack]
        let total: Int
        let offset: Int
        let hasMore: Bool
    }
}

import Foundation

struct LibrarySyncPayload: Codable {
    var id: String?
    var source: String?
    var name: String?
    var singer: String?
    var album: String?
    var cover: String?
    var urlParam: String?
    var duration: Double?
    var durationMs: Double?
    var song_count: Int?
    var favoritedAt: Int64?
    var sortOrder: Int?
    var mode: String?
    var orderedKeys: [String]?
    var index: Int?
    var partCount: Int?
    var coverPreset: String?
    var coverSize: ArtworkSizes?
    var musicServiceExtra: [String: String]?
    var playable: Bool?

    init(id: String? = nil, source: String? = nil, name: String? = nil, singer: String? = nil,
         album: String? = nil, cover: String? = nil, urlParam: String? = nil, duration: Double? = nil,
         song_count: Int? = nil, favoritedAt: Int64? = nil, sortOrder: Int? = nil, mode: String? = nil,
         orderedKeys: [String]? = nil, index: Int? = nil, partCount: Int? = nil, coverPreset: String? = nil,
         coverSize: ArtworkSizes? = nil, musicServiceExtra: [String: String]? = nil, playable: Bool? = nil) {
        self.id = id; self.source = source; self.name = name; self.singer = singer; self.album = album
        self.cover = cover; self.urlParam = urlParam; self.duration = duration; self.song_count = song_count; self.favoritedAt = favoritedAt
        self.sortOrder = sortOrder; self.mode = mode; self.orderedKeys = orderedKeys; self.index = index; self.partCount = partCount
        self.coverPreset = coverPreset; self.coverSize = coverSize; self.musicServiceExtra = musicServiceExtra; self.playable = playable
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Key.self)
        func string(_ names: String...) -> String? {
            for name in names {
                let key = Key(stringValue: name)
                if let value = try? c.decode(String.self, forKey: key), !value.isEmpty { return value }
                if let value = try? c.decode(Int64.self, forKey: key) { return String(value) }
                if let value = try? c.decode(Double.self, forKey: key), value.isFinite { return String(value) }
            }
            return nil
        }
        id = string("id"); source = string("source"); name = string("name", "title"); singer = string("singer", "artist", "author")
        album = string("album"); cover = string("cover", "coverUrl", "pic", "image"); urlParam = string("urlParam", "url_param")
        duration = string("duration").flatMap(Double.init); durationMs = string("durationMs").flatMap(Double.init)
        song_count = string("song_count", "songCount", "count").flatMap(Int.init)
        favoritedAt = string("favoritedAt").flatMap(Int64.init); sortOrder = string("sortOrder").flatMap(Int.init)
        mode = string("mode"); orderedKeys = try? c.decode([String].self, forKey: Key(stringValue: "orderedKeys"))
        index = string("index").flatMap(Int.init); partCount = string("partCount").flatMap(Int.init)
        coverPreset = string("coverPreset")
        coverSize = (try? c.decode(ArtworkSizes.self, forKey: Key(stringValue: "coverSize"))) ?? (try? c.decode(ArtworkSizes.self, forKey: Key(stringValue: "cover_size")))
        if let extra = try? c.nestedContainer(keyedBy: Key.self, forKey: Key(stringValue: "musicServiceExtra")) {
            var values: [String: String] = [:]
            for key in extra.allKeys {
                if let value = try? extra.decode(String.self, forKey: key) { values[key.stringValue] = value }
                else if let value = try? extra.decode(Int64.self, forKey: key) { values[key.stringValue] = String(value) }
            }
            musicServiceExtra = values
        }
        playable = try? c.decode(Bool.self, forKey: Key(stringValue: "playable"))
    }

    private struct Key: CodingKey {
        let stringValue: String
        var intValue: Int? { nil }
        init(stringValue: String) { self.stringValue = stringValue }
        init?(intValue: Int) { return nil }
    }
}

struct LibrarySyncRecord: Decodable {
    let version: Int64
    let itemType: String
    let itemKey: String
    let action: String
    let payload: LibrarySyncPayload?
    let serverUpdatedAt: Int64?
}

struct LibrarySyncChange: Encodable {
    let opId: String
    let itemType: String
    let itemKey: String
    let action: String
    let payload: LibrarySyncPayload?
    let baseVersion: Int64?
    let clientUpdatedAt: String

    init(opId: String = UUID().uuidString.lowercased(), itemType: String, itemKey: String, action: String, payload: LibrarySyncPayload?, baseVersion: Int64?, clientUpdatedAt: String = ISO8601DateFormatter().string(from: .now)) {
        self.opId = opId
        self.itemType = itemType
        self.itemKey = itemKey
        self.action = action
        self.payload = payload
        self.baseVersion = baseVersion
        self.clientUpdatedAt = clientUpdatedAt
    }
}

struct LibrarySyncSnapshotPage {
    let records: [LibrarySyncRecord]
    let supportsLibrarySort: Bool
}

private struct LibrarySyncPage: Decodable {
    let mode: String
    let snapshotVersion: Int64?
    let items: [LibrarySyncRecord]?
    let changes: [LibrarySyncRecord]
    let cursor: String?
    let hasMore: Bool
    let librarySort: Bool?
}
private struct LibraryPushRequest: Encodable { let changes: [LibrarySyncChange] }
private struct LibraryPushResult: Decodable {
    struct Item: Decodable, Hashable {
        let opId: String
        let itemType: String
        let itemKey: String
    }

    let accepted: Int
    let skipped: Int
    let appliedItems: [Item]?
    let rejectedItems: [Item]?

    func validate(_ changes: [LibrarySyncChange]) throws {
        guard rejectedItems?.isEmpty != false else { throw LibraryMutationError.rejected }
        if changes.count == 1, changes.first?.itemType == "library_sort_part" {
            guard accepted == 0, skipped == 0, appliedItems?.isEmpty != false else { throw APIError.invalidResponse }
            return
        }
        guard (0...changes.count).contains(accepted), skipped == changes.count - accepted else {
            throw APIError.invalidResponse
        }
        if let appliedItems {
            let expected = Set(changes.map { Item(opId: $0.opId, itemType: $0.itemType, itemKey: $0.itemKey) })
            guard appliedItems.count == changes.count, Set(appliedItems) == expected else {
                throw LibraryMutationError.rejected
            }
        } else if skipped > 0 {
            // 只有逐项确认才能区分无变更与 LWW 拒绝。
            throw LibraryMutationError.rejected
        }
    }
}

enum LibraryMutationError: LocalizedError {
    case rejected

    var errorDescription: String? { "部分云端变更未应用，请检查最新歌单后重试" }
}
private struct ListeningTrackPage: Decodable { let list: [ListeningTrack]; let total: Int; let hasMore: Bool }
struct ListeningTrack: Decodable {
    let source: String
    let songId: String
    let title: String
    let artist: String
    let album: String
    let coverUrl: String?
    let durationMs: Double?
}

final class AccountLibraryAPI {
    private let system: SystemAPIClient
    private let device: DeviceIdentityService
    init(system: SystemAPIClient, device: DeviceIdentityService) { self.system = system; self.device = device }

    /// 完整读取协议 2 快照；直到末页才替换旧数据，过期快照重新读取一次。
    func snapshot(token: String) async throws -> LibrarySyncSnapshotPage {
        do { return try await loadSnapshot(token: token) }
        catch let error as APIError where error.httpStatus == 409 { return try await loadSnapshot(token: token) }
    }

    private func loadSnapshot(token: String) async throws -> LibrarySyncSnapshotPage {
        let identity = try await device.credentials()
        var all: [LibrarySyncRecord] = []
        var cursor: String?
        var snapshotVersion: Int64?
        var supportsLibrarySort = false
        repeat {
            try Task.checkCancellation()
            var query = [URLQueryItem(name: "since", value: "0"), .init(name: "protocol", value: "2"), .init(name: "librarySort", value: "1"), .init(name: "limit", value: "500")]
            if let snapshotVersion, let cursor {
                query += [.init(name: "snapshotVersion", value: String(snapshotVersion)), .init(name: "cursor", value: cursor)]
            }
            let page: LibrarySyncPage = try await system.request(.get, path: "/api/sync/changes", query: query,
                credentials: .init(userToken: token, deviceID: identity.id))
            guard page.mode == "snapshot", let version = page.snapshotVersion, snapshotVersion == nil || snapshotVersion == version else { throw APIError.invalidResponse }
            snapshotVersion = version
            if page.librarySort == true { supportsLibrarySort = true }
            all += page.items ?? page.changes
            if page.hasMore {
                guard let next = page.cursor, next != cursor else { throw APIError.invalidResponse }
                cursor = next
            } else { cursor = nil }
        } while cursor != nil
        return .init(records: all, supportsLibrarySort: supportsLibrarySort)
    }

    func push(_ changes: [LibrarySyncChange], token: String) async throws {
        guard !changes.isEmpty else { return }
        let identity = try await device.credentials()
        for start in stride(from: 0, to: changes.count, by: 500) {
            try Task.checkCancellation()
            let batch = Array(changes[start..<min(start + 500, changes.count)])
            let result: LibraryPushResult = try await system.request(.post, path: "/api/sync/changes", body: LibraryPushRequest(changes: batch), credentials: .init(userToken: token, deviceID: identity.id))
            try result.validate(batch)
        }
    }

    func recentTracks(token: String) async throws -> [ListeningTrack] {
        let page: ListeningTrackPage = try await system.request(.get, path: "/api/listening/tracks", query: [.init(name: "sort", value: "lastListenedAt"), .init(name: "limit", value: "100")], credentials: .init(userToken: token))
        return page.list
    }
}

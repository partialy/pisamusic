import Foundation
import Observation

struct AccountLibrarySnapshot {
    let favorites: MusicCollectionDetail
    let recent: MusicCollectionDetail
    let owned: [MusicCollectionDetail]
    let collected: [MusicCollectionDetail]
    let records: [LibrarySyncRecord]

    init(records: [LibrarySyncRecord], recent: [ListeningTrack]) {
        self.records = records.filter { $0.action == "upsert" }
        let live = self.records
        let sorts = Dictionary(live.filter { $0.itemType == "library_sort" }.map { ($0.itemKey, $0.payload) }, uniquingKeysWith: { first, _ in first })
        let favoriteTracks = live.filter { $0.itemType == "favorite_song" }.sorted {
            ($0.payload?.favoritedAt ?? $0.serverUpdatedAt ?? $0.version) > ($1.payload?.favoritedAt ?? $1.serverUpdatedAt ?? $1.version)
        }.compactMap(Self.track)
        favorites = Self.detail(.favorites, title: "我的收藏", artwork: "FavoritesCover", tracks: Self.ordered(favoriteTracks, policy: sorts["favorites"] ?? nil))
        self.recent = Self.detail(.history, title: "听歌足迹", artwork: "HomeRadarFeature", tracks: recent.map { item in
            Self.track(source: item.source, id: item.songId, name: item.title, singer: item.artist, album: item.album, cover: item.coverUrl, duration: (item.durationMs ?? 0) / 1000)
        })
        let trackRecords = Dictionary(grouping: live.filter { $0.itemType == "playlist_track" }) { $0.itemKey.split(separator: "|", maxSplits: 1).first.map(String.init) ?? "" }
        owned = live.filter { $0.itemType == "user_playlist" }.sorted { $0.version > $1.version }.compactMap { record in
            let id = record.payload?.id ?? Self.keyParts(record.itemKey)?.1 ?? ""
            let tracks = (trackRecords[id] ?? []).sorted {
                let a = $0.payload?.sortOrder ?? Int.max, b = $1.payload?.sortOrder ?? Int.max
                return a == b ? $0.version < $1.version : a < b
            }.compactMap(Self.track)
            return Self.playlist(record, tracks: Self.ordered(tracks, policy: sorts[record.itemKey] ?? nil), owned: true)
        }
        collected = live.filter { $0.itemType == "favorite_playlist" }.sorted { $0.version > $1.version }.compactMap { Self.playlist($0, tracks: [], owned: false) }
    }

    private static func ordered(_ tracks: [TrackSummary], policy: LibrarySyncPayload?) -> [TrackSummary] {
        guard let mode = policy?.mode, mode != "default" else { return tracks }
        if mode == "manual", let keys = policy?.orderedKeys {
            let ranks = Dictionary(keys.enumerated().map { ($0.element, $0.offset) }, uniquingKeysWith: { first, _ in first })
            return tracks.enumerated().sorted { a, b in
                func rank(_ track: TrackSummary) -> Int {
                    guard let source = track.syncSource, let id = track.syncID else { return Int.max }
                    return ranks["\(source):\(id)"] ?? Int.max
                }
                let left = rank(a.element), right = rank(b.element)
                return left == right ? a.offset < b.offset : left < right
            }.map(\.element)
        }
        guard ["title_asc", "title_desc", "artist_asc", "artist_desc"].contains(mode) else { return tracks }
        return tracks.enumerated().sorted { a, b in
            let left = mode.hasPrefix("title") ? a.element.title : a.element.artist
            let right = mode.hasPrefix("title") ? b.element.title : b.element.artist
            let order = left.localizedStandardCompare(right)
            if order == .orderedSame { return a.offset < b.offset }
            return mode.hasSuffix("asc") ? order == .orderedAscending : order == .orderedDescending
        }.map(\.element)
    }

    static func detail(_ reference: MusicCollectionReference, title: String, artwork: String, tracks: [TrackSummary]) -> MusicCollectionDetail {
        .init(summary: .init(reference: reference, title: title, subtitle: "\(tracks.count) 首", artwork: artwork, trackCount: tracks.count), tracks: tracks)
    }

    private static func playlist(_ record: LibrarySyncRecord, tracks: [TrackSummary], owned: Bool) -> MusicCollectionDetail? {
        guard let data = record.payload else { return nil }
        let count = owned ? tracks.count : max(0, data.song_count ?? 0)
        let raw = ArtworkReference(raw: data.cover, source: data.source, sizes: data.coverSize)
        let reference = raw.candidates(size: 480).isEmpty ? tracks.first(where: { $0.artworkReference?.candidates(size: 480).isEmpty == false })?.artworkReference : raw
        return .init(summary: .init(reference: .playlist("account:\(record.itemKey)"), title: data.name ?? "未命名歌单", subtitle: "\(count) 首",
            artwork: "DefaultPlaylistCover", trackCount: count, remoteArtworkURL: reference?.candidates(size: 480).first, syncItemKey: record.itemKey, syncItemType: record.itemType, artworkReference: reference), tracks: tracks)
    }

    private static func track(_ record: LibrarySyncRecord) -> TrackSummary? {
        guard let p = record.payload else { return nil }
        let key = record.itemKey.split(separator: "|", maxSplits: 1).last.map(String.init) ?? record.itemKey
        guard let source = p.source ?? keyParts(key)?.0, let id = p.id ?? keyParts(key)?.1, !id.isEmpty else { return nil }
        return track(source: source, id: id, name: p.name ?? "未知歌曲", singer: p.singer ?? "未知歌手", album: p.album ?? "", cover: p.cover,
                     duration: p.durationMs.map { $0 / 1000 } ?? (source == "local" ? 0 : p.duration ?? 0), urlParam: p.urlParam, coverSize: p.coverSize, extra: p.musicServiceExtra, playable: p.playable)
    }

    private static func track(source: String, id: String, name: String, singer: String, album: String, cover: String?, duration: Double, urlParam: String? = nil, coverSize: ArtworkSizes? = nil, extra: [String: String]? = nil, playable: Bool? = nil) -> TrackSummary {
        let source = source.lowercased()
        let label = MusicSource(rawValue: source)?.shortLabel ?? source.uppercased()
        let reference = ArtworkReference(raw: cover, source: source, sizes: coverSize)
        return .init(id: "account-\(source):\(id)", title: name.isEmpty ? "未知歌曲" : name, artist: singer, album: album, artwork: "DefaultTrackCover",
            duration: duration.isFinite ? max(0, duration) : 0, sourceTag: label, remoteArtworkURL: reference.candidates(size: 480).first, syncSource: source, syncID: id, syncURLParam: urlParam, artworkReference: reference, musicServiceExtra: MusicSource(rawValue: source)?.playbackFields(extra), playable: playable)
    }

    private static func keyParts(_ key: String) -> (String, String)? {
        let parts = key.split(separator: ":", maxSplits: 1).map(String.init)
        return parts.count == 2 ? (parts[0], parts[1]) : nil
    }
}

/// 账号切换时立即隔离云端快照；所有真实歌单和收藏写入沿用同步协议。
@Observable
final class AccountLibraryStore {
    private let account: AccountSessionStore
    private let api: AccountLibraryAPI
    private var loadedGeneration: Int?
    private var snapshot: AccountLibrarySnapshot?
    private var requestID = UUID()
    private var loadingGeneration: Int?
    private(set) var isLoading = false
    private(set) var isMutating = false
    private(set) var error: String?

    init(account: AccountSessionStore) { self.account = account; api = account.services.library }
    var isActive: Bool { account.hasRealSession }
    var playbackIdentity: PlaybackIdentity { account.playbackIdentity }
    var current: AccountLibrarySnapshot? { loadedGeneration == account.identityGeneration ? snapshot : nil }
    var favorites: MusicCollectionDetail { current?.favorites ?? AccountLibrarySnapshot.detail(.favorites, title: "我的收藏", artwork: "FavoritesCover", tracks: []) }
    var recent: MusicCollectionDetail { current?.recent ?? AccountLibrarySnapshot.detail(.history, title: "听歌足迹", artwork: "HomeRadarFeature", tracks: []) }
    var owned: [MusicCollectionSummary] { current?.owned.map(\.summary) ?? [] }
    var collected: [MusicCollectionSummary] { current?.collected.map(\.summary) ?? [] }

    func detail(_ reference: MusicCollectionReference) -> MusicCollectionDetail? {
        guard isActive else { return nil }
        switch reference {
        case .favorites: return favorites
        case .history: return recent
        default: return ((current?.owned ?? []) + (current?.collected ?? [])).first { $0.summary.reference == reference }
        }
    }

    func refresh(force: Bool = false) async {
        guard let token = account.userCredentials?.userToken else {
            snapshot = nil; loadedGeneration = nil; error = nil; isLoading = false; requestID = UUID(); return
        }
        let generation = account.identityGeneration
        if isLoading && loadingGeneration == generation && !force { return }
        loadingGeneration = generation
        let request = UUID(); requestID = request
        isLoading = true; error = nil
        defer { if requestID == request { isLoading = false } }
        do {
            async let records = api.snapshot(token: token)
            async let recent = api.recentTracks(token: token)
            async let listening: Void = account.refreshListening()
            async let profile: Void = account.refreshProfile()
            let result = try await AccountLibrarySnapshot(records: records, recent: recent)
            _ = try? await listening
            _ = try? await profile
            guard requestID == request, generation == account.identityGeneration, !Task.isCancelled else { return }
            snapshot = result; loadedGeneration = generation
        } catch is CancellationError {} catch {
            if requestID == request, generation == account.identityGeneration { self.error = error.localizedDescription }
        }
    }

    func create(title: String) async throws {
        let name = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty, name.count <= 100 else { throw APIError.invalidRequest }
        let id = UUID().uuidString.lowercased()
        try await mutate([.init(itemType: "user_playlist", itemKey: "local:\(id)", action: "upsert", payload: .init(id: id, source: "local", name: name, cover: "", song_count: 0), baseVersion: nil)])
    }

    func remove(_ references: Set<MusicCollectionReference>) async throws {
        let collections = (owned + collected).filter { references.contains($0.reference) }
        let changes = collections.compactMap { collection -> LibrarySyncChange? in
            guard let key = collection.syncItemKey, let type = collection.syncItemType else { return nil }
            return deletion(type: type, key: key)
        }
        try await mutate(changes)
    }

    func contains(_ track: TrackSummary) -> Bool {
        favorites.tracks.contains { $0.syncSource == track.syncSource && $0.syncID == track.syncID }
    }

    func setFavorites(_ tracks: [TrackSummary], enabled: Bool) async throws {
        var seen = Set<String>()
        let changes = tracks.compactMap { track -> LibrarySyncChange? in
            guard let source = track.syncSource, source != "local", let id = track.syncID, !id.isEmpty,
                  seen.insert("\(source):\(id)").inserted, contains(track) != enabled else { return nil }
            let key = "\(source):\(id)"
            if !enabled { return deletion(type: "favorite_song", key: key) }
            let payload = LibrarySyncPayload(id: id, source: source, name: track.title, singer: track.artist, album: track.album,
                cover: track.artworkReference?.raw ?? track.remoteArtworkURL?.absoluteString, urlParam: track.syncURLParam ?? id, duration: track.duration,
                favoritedAt: Int64(Date().timeIntervalSince1970 * 1000), coverSize: track.artworkReference?.sizes, musicServiceExtra: track.musicServiceExtra, playable: track.playable)
            return .init(itemType: "favorite_song", itemKey: key, action: "upsert", payload: payload, baseVersion: nil)
        }
        try await mutate(changes)
    }

    private func deletion(type: String, key: String) -> LibrarySyncChange {
        let version = current?.records.first { $0.itemType == type && $0.itemKey == key }?.version
        return .init(itemType: type, itemKey: key, action: "delete", payload: nil, baseVersion: version)
    }

    private func mutate(_ changes: [LibrarySyncChange]) async throws {
        guard !changes.isEmpty else { return }
        guard let token = account.userCredentials?.userToken, !isMutating else { throw APIError.invalidRequest }
        let generation = account.identityGeneration
        isMutating = true
        defer { isMutating = false }
        try await api.push(changes, token: token)
        guard generation == account.identityGeneration else { throw CancellationError() }
        await refresh(force: true)
        if let error { throw APIError.server(status: 0, code: 0, key: nil, message: "云端已更新，刷新失败：\(error)", retryAfter: nil) }
        guard let current, changes.allSatisfy({ change in
            let exists = current.records.contains { $0.itemKey == change.itemKey && $0.itemType == change.itemType }
            return exists == (change.action == "upsert")
        }) else { throw APIError.server(status: 409, code: 409, key: nil, message: "云端资料已变化，请刷新后重试", retryAfter: nil) }
    }
}

import Foundation
import Observation

struct AccountLibrarySnapshot {
    let favorites: MusicCollectionDetail
    let favoriteKeys: Set<String>
    let recent: MusicCollectionDetail
    let owned: [MusicCollectionDetail]
    let collected: [MusicCollectionDetail]
    let records: [LibrarySyncRecord]
    let supportsLibrarySort: Bool

    init(records: [LibrarySyncRecord], recent: [ListeningTrack], supportsLibrarySort: Bool = false) {
        self.supportsLibrarySort = supportsLibrarySort
        self.records = records.filter { $0.action == "upsert" }
        let live = self.records
        let sorts = Dictionary(live.filter { $0.itemType == "library_sort" }.map { ($0.itemKey, $0.payload) }, uniquingKeysWith: { first, _ in first })
        let favoriteTracks = live.filter { $0.itemType == "favorite_song" }.sorted {
            ($0.payload?.favoritedAt ?? $0.serverUpdatedAt ?? $0.version) > ($1.payload?.favoritedAt ?? $1.serverUpdatedAt ?? $1.version)
        }.compactMap(Self.track)
        favoriteKeys = Set(favoriteTracks.compactMap(\.favoriteSyncKey))
        favorites = .favorites(Self.ordered(favoriteTracks, policy: sorts["favorites"] ?? nil))
        self.recent = Self.detail(.history, title: "听歌足迹", artwork: "HomeRadarFeature", tracks: recent.map { item in
            TrackSummary.catalogTrack(source: item.source, id: item.songId, name: item.title, singer: item.artist, album: item.album, cover: item.coverUrl, duration: (item.durationMs ?? 0) / 1000)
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
        return TrackSummary.catalogTrack(source: source, id: id, name: p.name ?? "未知歌曲", singer: p.singer ?? "未知歌手", album: p.album ?? "", cover: p.cover,
                     duration: p.durationMs.map { $0 / 1000 } ?? (source == "local" ? 0 : p.duration ?? 0), urlParam: p.urlParam, coverSize: p.coverSize, extra: p.musicServiceExtra, playable: p.playable)
    }

    static func keyParts(_ key: String) -> (String, String)? {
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
    var favorites: MusicCollectionDetail { current?.favorites ?? .favorites([]) }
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
            async let snapshotPage = api.snapshot(token: token)
            async let recent = api.recentTracks(token: token)
            async let listening: Void = account.refreshListening()
            async let profile: Void = account.refreshProfile()
            let page = try await snapshotPage
            let result = try await AccountLibrarySnapshot(records: page.records, recent: recent, supportsLibrarySort: page.supportsLibrarySort)
            _ = try? await listening
            _ = try? await profile
            guard requestID == request, generation == account.identityGeneration, !Task.isCancelled else { return }
            snapshot = result; loadedGeneration = generation
        } catch is CancellationError {} catch {
            if requestID == request, generation == account.identityGeneration { self.error = error.localizedDescription }
        }
    }

    /// 归一化在线歌单同步键（兼容首页 home-kg/wy、搜索及历史 import_kg/import_wy 键）。
    static func normalizedPlaylistSyncKey(for summary: MusicCollectionSummary) -> (source: String, id: String, key: String)? {
        func normalizeSource(_ raw: String) -> String {
            let lower = raw.lowercased()
            if lower == "import_kg" { return "kg" }
            if lower == "import_wy" { return "wy" }
            return lower
        }
        if let syncKey = summary.syncItemKey, let sep = syncKey.firstIndex(of: ":") {
            let source = normalizeSource(String(syncKey[..<sep]))
            let id = String(syncKey[syncKey.index(after: sep)...])
            guard !source.isEmpty, !id.isEmpty, source != "local" else { return nil }
            return (source, id, "\(source):\(id)")
        }
        if let home = HomePlaylistSource.parse(summary.reference) {
            return (home.source.rawValue, home.id, "\(home.source.rawValue):\(home.id)")
        }
        if let search = SearchCollectionKey(summary.reference), !search.artist {
            let source = search.source.rawValue
            return (source, search.id, "\(source):\(search.id)")
        }
        return nil
    }

    func isPlaylistCollected(_ summary: MusicCollectionSummary) -> Bool {
        if let normalized = Self.normalizedPlaylistSyncKey(for: summary) {
            return collected.contains {
                Self.normalizedPlaylistSyncKey(for: $0)?.key == normalized.key
            }
        }
        return collected.contains { $0.reference == summary.reference }
    }

    func setPlaylistFavorite(_ summary: MusicCollectionSummary, enabled: Bool) async throws {
        guard let normalized = Self.normalizedPlaylistSyncKey(for: summary) else { throw APIError.invalidRequest }
        if !enabled {
            let existingKey = collected.first { Self.normalizedPlaylistSyncKey(for: $0)?.key == normalized.key }?.syncItemKey ?? normalized.key
            try await mutate([deletion(type: "favorite_playlist", key: existingKey)])
            return
        }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let payload = LibrarySyncPayload(
            id: normalized.id,
            source: normalized.source,
            name: summary.title,
            cover: summary.artworkReference?.raw ?? summary.remoteArtworkURL?.absoluteString,
            song_count: summary.trackCount,
            favoritedAt: nowMs,
            coverSize: summary.artworkReference?.sizes
        )
        let baseVersion = currentVersion(type: "favorite_playlist", key: normalized.key)
        try await mutate([.init(itemType: "favorite_playlist", itemKey: normalized.key, action: "upsert", payload: payload, baseVersion: baseVersion)])
    }

    func create(title: String) async throws {
        _ = try await createPlaylist(title: title, tracks: [])
    }

    func createPlaylist(title: String, tracks: [TrackSummary] = []) async throws -> TrackAddResult {
        let name = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty, name.count <= 100 else { throw LocalPlaylistError.invalidTitle }
        let id = UUID().uuidString.lowercased()
        let playlistKey = "local:\(id)"
        var seen = Set<String>()
        var validTracks: [TrackSummary] = []
        var existingCount = 0
        var unavailableCount = 0
        for track in tracks {
            guard let key = track.favoriteSyncKey else { unavailableCount += 1; continue }
            if seen.insert(key).inserted { validTracks.append(track) }
            else { existingCount += 1 }
        }
        // 自动封面仅看最后一首有效新增歌曲（与 appendTracks 及 Android LocalPlaylistAutoCoverRules 一致）。
        let coverTrack: TrackSummary? = validTracks.last.flatMap { track in
            let hasRemote = track.remoteArtworkURL != nil || (track.artworkReference?.raw?.isEmpty == false)
            return hasRemote ? track : nil
        }
        var changes: [LibrarySyncChange] = [
            .init(
                itemType: "user_playlist",
                itemKey: playlistKey,
                action: "upsert",
                payload: .init(
                    id: id,
                    source: "local",
                    name: name,
                    cover: coverTrack?.artworkReference?.raw ?? coverTrack?.remoteArtworkURL?.absoluteString ?? "",
                    song_count: validTracks.count,
                    coverSize: coverTrack?.artworkReference?.sizes
                ),
                baseVersion: nil
            )
        ]
        for (index, track) in validTracks.enumerated() {
            guard let source = track.syncSource, let songID = track.syncID, let trackKey = track.favoriteSyncKey else { continue }
            changes.append(.init(
                itemType: "playlist_track",
                itemKey: "\(id)|\(trackKey)",
                action: "upsert",
                payload: .init(
                    id: songID,
                    source: source,
                    name: track.title,
                    singer: track.artist,
                    album: track.album,
                    cover: track.artworkReference?.raw ?? track.remoteArtworkURL?.absoluteString,
                    urlParam: track.syncURLParam ?? songID,
                    duration: track.duration,
                    sortOrder: index,
                    coverSize: track.artworkReference?.sizes,
                    musicServiceExtra: track.musicServiceExtra,
                    playable: track.playable
                ),
                baseVersion: nil
            ))
        }
        try await mutate(changes)
        return .init(added: validTracks.count, existing: existingCount, unavailable: unavailableCount)
    }

    func renamePlaylist(_ reference: MusicCollectionReference, title: String) async throws {
        let name = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty, name.count <= 100 else { throw LocalPlaylistError.invalidTitle }
        guard let record = ownedPlaylistRecord(for: reference), let payload = record.payload else { throw LocalPlaylistError.missing }
        var updated = payload
        updated.name = name
        try await mutate([.init(itemType: "user_playlist", itemKey: record.itemKey, action: "upsert", payload: updated, baseVersion: record.version)])
    }

    func appendTracks(_ tracks: [TrackSummary], to reference: MusicCollectionReference) async throws -> TrackAddResult {
        guard let record = ownedPlaylistRecord(for: reference), let playlistPayload = record.payload else { throw LocalPlaylistError.missing }
        let playlistID = playlistPayload.id ?? AccountLibrarySnapshot.keyParts(record.itemKey)?.1 ?? ""
        guard !playlistID.isEmpty else { throw LocalPlaylistError.missing }
        let existingRecords = (current?.records ?? []).filter {
            $0.itemType == "playlist_track" && $0.itemKey.hasPrefix("\(playlistID)|")
        }
        var seen = Set(existingRecords.map { $0.itemKey })
        var maxOrder = existingRecords.compactMap { $0.payload?.sortOrder }.max() ?? -1
        var addedTracks: [TrackSummary] = []
        var existingCount = 0
        var unavailableCount = 0
        for track in tracks {
            guard let trackKey = track.favoriteSyncKey else { unavailableCount += 1; continue }
            let itemKey = "\(playlistID)|\(trackKey)"
            if seen.insert(itemKey).inserted { addedTracks.append(track) }
            else { existingCount += 1 }
        }
        guard !addedTracks.isEmpty else {
            return .init(added: 0, existing: existingCount, unavailable: unavailableCount)
        }
        var changes: [LibrarySyncChange] = []
        for track in addedTracks {
            guard let source = track.syncSource, let songID = track.syncID, let trackKey = track.favoriteSyncKey else { continue }
            maxOrder += 1
            let itemKey = "\(playlistID)|\(trackKey)"
            changes.append(.init(
                itemType: "playlist_track",
                itemKey: itemKey,
                action: "upsert",
                payload: .init(
                    id: songID,
                    source: source,
                    name: track.title,
                    singer: track.artist,
                    album: track.album,
                    cover: track.artworkReference?.raw ?? track.remoteArtworkURL?.absoluteString,
                    urlParam: track.syncURLParam ?? songID,
                    duration: track.duration,
                    sortOrder: maxOrder,
                    coverSize: track.artworkReference?.sizes,
                    musicServiceExtra: track.musicServiceExtra,
                    playable: track.playable
                ),
                baseVersion: currentVersion(type: "playlist_track", key: itemKey)
            ))
        }
        // 自动封面仅看最后一首真正新增的歌曲（与 Android LocalPlaylistAutoCoverRules 一致）。
        var updatedPlaylist = playlistPayload
        updatedPlaylist.song_count = existingRecords.count + addedTracks.count
        if let lastAdded = addedTracks.last,
           let lastCover = lastAdded.artworkReference?.raw ?? lastAdded.remoteArtworkURL?.absoluteString,
           !lastCover.isEmpty {
            updatedPlaylist.cover = lastCover
            updatedPlaylist.coverSize = lastAdded.artworkReference?.sizes
        }
        changes.append(.init(itemType: "user_playlist", itemKey: record.itemKey, action: "upsert", payload: updatedPlaylist, baseVersion: record.version))
        try await mutate(changes)
        return .init(added: addedTracks.count, existing: existingCount, unavailable: unavailableCount)
    }

    func removeTracks(_ tracks: [TrackSummary], from reference: MusicCollectionReference) async throws {
        guard let record = ownedPlaylistRecord(for: reference), let playlistPayload = record.payload else { throw LocalPlaylistError.missing }
        let playlistID = playlistPayload.id ?? AccountLibrarySnapshot.keyParts(record.itemKey)?.1 ?? ""
        guard !playlistID.isEmpty else { throw LocalPlaylistError.missing }
        let existingKeys = Set((current?.records ?? []).filter {
            $0.itemType == "playlist_track" && $0.itemKey.hasPrefix("\(playlistID)|")
        }.map(\.itemKey))
        var removed = Set<String>()
        var changes: [LibrarySyncChange] = []
        for track in tracks {
            guard let trackKey = track.favoriteSyncKey else { continue }
            let itemKey = "\(playlistID)|\(trackKey)"
            guard existingKeys.contains(itemKey), removed.insert(itemKey).inserted else { continue }
            changes.append(deletion(type: "playlist_track", key: itemKey))
        }
        guard !changes.isEmpty else { return }
        var updatedPlaylist = playlistPayload
        updatedPlaylist.song_count = max(0, existingKeys.count - removed.count)
        changes.append(.init(itemType: "user_playlist", itemKey: record.itemKey, action: "upsert", payload: updatedPlaylist, baseVersion: record.version))
        try await mutate(changes)
    }

    func reorderTracks(_ tracks: [TrackSummary], in reference: MusicCollectionReference) async throws {
        guard let record = ownedPlaylistRecord(for: reference), let playlistPayload = record.payload else { throw LocalPlaylistError.missing }
        let playlistID = playlistPayload.id ?? AccountLibrarySnapshot.keyParts(record.itemKey)?.1 ?? ""
        guard !playlistID.isEmpty else { throw LocalPlaylistError.missing }
        if current?.supportsLibrarySort == true {
            let orderedKeys = tracks.compactMap(\.favoriteSyncKey)
            let baseVersion = currentVersion(type: "library_sort", key: record.itemKey)
            if orderedKeys.count > 1000 {
                guard orderedKeys.count <= 100_000, Set(orderedKeys).count == orderedKeys.count,
                      try JSONEncoder().encode(orderedKeys).count <= 1_572_864 else {
                    throw APIError.server(status: 400, code: 400, key: nil, message: "歌单排序超出服务端上限", retryAfter: nil)
                }
                try await performMutation { token, verify in
                    let opID = UUID().uuidString.lowercased()
                    let chunkSize = 1000
                    var partCount = 0
                    for start in stride(from: 0, to: orderedKeys.count, by: chunkSize) {
                        try verify()
                        let chunk = Array(orderedKeys[start..<min(start + chunkSize, orderedKeys.count)])
                        let partChange = LibrarySyncChange(
                            opId: opID,
                            itemType: "library_sort_part",
                            itemKey: record.itemKey,
                            action: "upsert",
                            payload: .init(orderedKeys: chunk, index: partCount),
                            baseVersion: nil
                        )
                        try await api.push([partChange], token: token)
                        partCount += 1
                    }
                    try verify()
                    let finalChange = LibrarySyncChange(
                        opId: opID,
                        itemType: "library_sort",
                        itemKey: record.itemKey,
                        action: "upsert",
                        payload: .init(mode: "manual", partCount: partCount),
                        baseVersion: baseVersion
                    )
                    try await api.push([finalChange], token: token)
                }
                return
            }
            let sortPayload = LibrarySyncPayload(mode: "manual", orderedKeys: orderedKeys)
            try await mutate([.init(
                itemType: "library_sort",
                itemKey: record.itemKey,
                action: "upsert",
                payload: sortPayload,
                baseVersion: baseVersion
            )])
            return
        }
        let existingByKey = Dictionary((current?.records ?? []).filter {
            $0.itemType == "playlist_track" && $0.itemKey.hasPrefix("\(playlistID)|")
        }.map { ($0.itemKey, $0) }, uniquingKeysWith: { first, _ in first })
        var changes: [LibrarySyncChange] = []
        for (index, track) in tracks.enumerated() {
            guard let trackKey = track.favoriteSyncKey else { continue }
            let itemKey = "\(playlistID)|\(trackKey)"
            guard let existing = existingByKey[itemKey], var payload = existing.payload else { continue }
            payload.sortOrder = index
            changes.append(.init(itemType: "playlist_track", itemKey: itemKey, action: "upsert", payload: payload, baseVersion: existing.version))
        }
        try await mutate(changes)
    }

    private func ownedPlaylistRecord(for reference: MusicCollectionReference) -> LibrarySyncRecord? {
        guard let key = owned.first(where: { $0.reference == reference })?.syncItemKey else { return nil }
        return current?.records.first { $0.itemType == "user_playlist" && $0.itemKey == key }
    }

    private func currentVersion(type: String, key: String) -> Int64? {
        current?.records.first { $0.itemType == type && $0.itemKey == key }?.version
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
        guard let key = track.favoriteSyncKey else { return false }
        return current?.favoriteKeys.contains(key) == true
    }

    func setFavorites(_ tracks: [TrackSummary], enabled: Bool) async throws {
        var seen = Set<String>()
        let changes = tracks.compactMap { track -> LibrarySyncChange? in
            guard let key = track.favoriteSyncKey, let source = track.syncSource, let id = track.syncID,
                  seen.insert(key).inserted, contains(track) != enabled else { return nil }
            if !enabled { return deletion(type: "favorite_song", key: key) }
            let payload = LibrarySyncPayload(id: id, source: source, name: track.title, singer: track.artist, album: track.album,
                cover: track.artworkReference?.raw ?? track.remoteArtworkURL?.absoluteString, urlParam: track.syncURLParam ?? id, duration: track.duration,
                favoritedAt: Int64(Date().timeIntervalSince1970 * 1000), coverSize: track.artworkReference?.sizes, musicServiceExtra: track.musicServiceExtra, playable: track.playable)
            return .init(itemType: "favorite_song", itemKey: key, action: "upsert", payload: payload, baseVersion: currentVersion(type: "favorite_song", key: key))
        }
        try await mutate(changes)
    }

    private func deletion(type: String, key: String) -> LibrarySyncChange {
        return .init(itemType: type, itemKey: key, action: "delete", payload: nil, baseVersion: currentVersion(type: type, key: key))
    }

    private func mutate(_ changes: [LibrarySyncChange]) async throws {
        guard !changes.isEmpty else { return }
        try await performMutation { token, _ in try await api.push(changes, token: token) }
    }

    /// 服务端逐项确认成功后才报成功，拒绝与部分成功均刷新当前账号的权威快照。
    private func performMutation(_ send: (String, () throws -> Void) async throws -> Void) async throws {
        guard let token = account.userCredentials?.userToken, !isMutating else { throw APIError.invalidRequest }
        let generation = account.identityGeneration
        func verify() throws {
            try Task.checkCancellation()
            guard generation == account.identityGeneration else { throw CancellationError() }
        }
        isMutating = true
        defer { isMutating = false }
        do {
            try await send(token, verify)
            try verify()
        } catch {
            try verify()
            await refresh(force: true)
            try verify()
            throw error
        }
        await refresh(force: true)
        try verify()
        if let error {
            throw APIError.server(status: 0, code: 0, key: nil, message: "云端已更新，刷新失败：\(error)", retryAfter: nil)
        }
    }
}

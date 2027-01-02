import Foundation
import Observation

/// 全窗口共享的设备本地歌单状态。列表只加载摘要，进入详情时读取曲目。
@Observable
final class LibraryPlaylistStore {
    @ObservationIgnored private let database: LocalPlaylistDatabase?
    @ObservationIgnored private var loadTask: Task<Void, Never>?
    private(set) var summaries: [MusicCollectionSummary] = []
    private(set) var isLoading = false
    private(set) var isSaving = false
    private(set) var error: String?
    private var loaded = false
    private var revisions: [MusicCollectionReference: Int] = [:]
    private var previewTracks: [MusicCollectionReference: [TrackSummary]] = [:]
    private var hiddenPreview: Set<MusicCollectionReference> = []

    init(database: LocalPlaylistDatabase? = nil) { self.database = database }

    static func localID(_ reference: MusicCollectionReference) -> String? {
        guard case .playlist(let id) = reference, id.hasPrefix("local-"), UUID(uuidString: String(id.dropFirst(6))) != nil else { return nil }
        return id
    }

    func collections(in catalog: [MusicCollectionSummary]) -> [MusicCollectionSummary] {
        database == nil ? summaries + catalog.filter { !hiddenPreview.contains($0.reference) } : summaries
    }

    func restore() async {
        guard !loaded, let database else { return }
        if let loadTask { await loadTask.value; return }
        isLoading = true
        let task = Task { [weak self] in
            guard let self else { return }
            defer { self.loadTask = nil; self.isLoading = false }
            do {
                self.summaries = try await database.list().map(self.summary)
                self.loaded = true
                self.error = nil
            } catch {
                self.error = "无法读取本地歌单"
            }
        }
        loadTask = task
        await task.value
    }

    func revision(for reference: MusicCollectionReference) -> Int { revisions[reference] ?? 0 }

    func detail(_ reference: MusicCollectionReference) async throws -> MusicCollectionDetail? {
        await restore()
        if error != nil { throw LocalPlaylistError.readFailed }
        guard let summary = summaries.first(where: { $0.reference == reference }) else { return nil }
        let tracks: [TrackSummary]
        if let database, let id = Self.localID(reference) {
            do { tracks = try await database.tracks(id) }
            catch { throw LocalPlaylistError.readFailed }
        }
        else { tracks = previewTracks[reference] ?? [] }
        try Task.checkCancellation()
        return .init(summary: summary, tracks: tracks)
    }

    func create(title: String, tracks: [TrackSummary] = []) async throws -> TrackAddResult {
        try await edit {
            if let database {
                let (info, result) = try await database.create(title: title, tracks: tracks)
                update(summary(info))
                return result
            }
            let title = try LocalPlaylistDatabase.validTitle(title)
            let id = "local-" + UUID().uuidString.lowercased()
            let item = summary(.init(id: id, title: title, count: tracks.count, cover: tracks.first))
            previewTracks[item.reference] = tracks
            update(item)
            return .init(added: tracks.count)
        }
    }

    func append(_ tracks: [TrackSummary], to reference: MusicCollectionReference) async throws -> TrackAddResult {
        try await edit {
            guard let id = Self.localID(reference) else { throw LocalPlaylistError.missing }
            if let database {
                let (info, result) = try await database.append(tracks, to: id)
                if result.added > 0 { update(summary(info)) }
                return result
            }
            guard let title = summaries.first(where: { $0.reference == reference })?.title else { throw LocalPlaylistError.missing }
            let old = previewTracks[reference] ?? []
            var keys = Set(old.map(\.collectionKey))
            let added = tracks.filter { keys.insert($0.collectionKey).inserted }
            let all = old + added
            previewTracks[reference] = all
            update(summary(.init(id: id, title: title, count: all.count, cover: all.first)))
            return .init(added: added.count, existing: tracks.count - added.count)
        }
    }

    func rename(_ reference: MusicCollectionReference, title: String) async throws {
        try await edit {
            guard let id = Self.localID(reference) else { throw LocalPlaylistError.missing }
            if let database {
                update(summary(try await database.rename(id, title: title)))
            } else {
                let tracks = previewTracks[reference] ?? []
                update(summary(.init(id: id, title: try LocalPlaylistDatabase.validTitle(title), count: tracks.count, cover: tracks.first)))
            }
        }
    }

    func remove(_ references: Set<MusicCollectionReference>) async throws {
        try await edit {
            if let database { try await database.delete(references.compactMap { Self.localID($0) }) }
            else { hiddenPreview.formUnion(references) }
            summaries.removeAll { references.contains($0.reference) }
            for reference in references {
                previewTracks.removeValue(forKey: reference)
                revisions[reference, default: 0] += 1
            }
        }
    }

    func removeTracks(_ tracks: [TrackSummary], from reference: MusicCollectionReference) async throws {
        try await edit {
            guard let id = Self.localID(reference) else { throw LocalPlaylistError.missing }
            let keys = Set(tracks.map(\.collectionKey))
            if let database { update(summary(try await database.remove(keys, from: id))) }
            else {
                let remaining = (previewTracks[reference] ?? []).filter { !keys.contains($0.collectionKey) }
                applyPreview(remaining, reference: reference, id: id)
            }
        }
    }

    func reorder(_ tracks: [TrackSummary], in reference: MusicCollectionReference) async throws {
        try await edit {
            guard let id = Self.localID(reference) else { throw LocalPlaylistError.missing }
            if let database { update(summary(try await database.reorder(tracks.map(\.collectionKey), in: id))) }
            else { applyPreview(tracks, reference: reference, id: id) }
        }
    }

    private func edit<Value>(_ operation: () async throws -> Value) async throws -> Value {
        guard !isSaving else { throw LocalPlaylistError.busy }
        isSaving = true
        defer { isSaving = false }
        await restore()
        if error != nil { throw LocalPlaylistError.readFailed }
        do { return try await operation() }
        catch let error as LocalPlaylistError { throw error }
        catch { throw LocalPlaylistError.writeFailed }
    }

    private func applyPreview(_ tracks: [TrackSummary], reference: MusicCollectionReference, id: String) {
        let title = summaries.first { $0.reference == reference }?.title ?? "本地歌单"
        previewTracks[reference] = tracks
        update(summary(.init(id: id, title: title, count: tracks.count, cover: tracks.first)))
    }

    private func update(_ item: MusicCollectionSummary) {
        if let index = summaries.firstIndex(where: { $0.reference == item.reference }) { summaries[index] = item }
        else { summaries.insert(item, at: 0) }
        revisions[item.reference, default: 0] += 1
    }

    private func summary(_ info: LocalPlaylistInfo) -> MusicCollectionSummary {
        .init(reference: .playlist(info.id), title: info.title, subtitle: "本地歌单",
              artwork: info.cover?.artwork ?? "DefaultPlaylistCover", trackCount: info.count,
              remoteArtworkURL: info.cover?.remoteArtworkURL, artworkReference: info.cover?.artworkReference)
    }
}

import Foundation

/// 换队列前保存的完整播放快照，恢复时保留顺序、当前位置和播放模式。
nonisolated struct PlaybackQueueHistoryEntry: Identifiable, Codable, Equatable, Sendable {
    let id: UUID
    let title: String
    let tracks: [TrackSummary]
    let currentIndex: Int
    let position: TimeInterval
    let playMode: PlayMode
    let createdAt: Date
    let updatedAt: Date

    var currentTrack: TrackSummary { tracks[currentIndex] }
}

/// 播放队列历史仓库；正式播放历史按账号及环境隔离。
struct PlaybackQueueHistoryRepository {
    let key: String
    private var database: PlaybackQueueDatabase { .init(scope: key) }

    init(key: String = "pisa.mockQueueHistory.v1") { self.key = key }

    init(environment: APIEnvironment, userID: String?) {
        key = "pisa.queueHistory.\(environment.rawValue).\(userID ?? "guest")"
    }

    func load() -> [PlaybackQueueHistoryEntry]? {
        try? database.load(.history)
    }

    func save(_ entries: [PlaybackQueueHistoryEntry]) {
        database.saveHistory(entries)
    }

    func loadCurrent() -> PlaybackQueueHistoryEntry? { try? database.load(.current).first }

    func saveCurrent(_ entry: PlaybackQueueHistoryEntry, replaceTracks: Bool, history: [PlaybackQueueHistoryEntry]? = nil) {
        database.saveCurrent(entry, replaceTracks: replaceTracks, history: history)
    }

    static func examples(from tracks: [TrackSummary]) -> [PlaybackQueueHistoryEntry] {
        guard tracks.count >= 6 else { return [] }
        let now = Date()
        let byID = Dictionary(tracks.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        let seedIDs = ["morning", "night", "weekend"]
        let samples = seedIDs.compactMap { id -> (String, [TrackSummary])? in
            guard let definition = MockMusicCatalogData.playlistDefinitions.first(where: { $0.id == id }) else { return nil }
            let songs = definition.trackIDs.compactMap { byID[$0] }
            return songs.isEmpty ? nil : (definition.title, songs)
        }
        return samples.enumerated().map { index, sample in
            let date = now.addingTimeInterval(-Double(index + 1) * 3600)
            return PlaybackQueueHistoryEntry(
                id: UUID(), title: sample.0, tracks: sample.1,
                currentIndex: min(index, sample.1.count - 1), position: 28,
                playMode: .order, createdAt: date, updatedAt: date
            )
        }
    }
}

typealias MockQueueHistoryRepository = PlaybackQueueHistoryRepository

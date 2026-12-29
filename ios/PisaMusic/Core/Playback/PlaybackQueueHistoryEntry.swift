import Foundation

/// 换队列前保存的完整播放快照，恢复时保留顺序、当前位置和播放模式。
struct PlaybackQueueHistoryEntry: Identifiable, Codable {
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

/// 模拟服务本地队列历史；预览不使用持久化，正式应用跨启动保留历史。
struct MockQueueHistoryRepository {
    let defaults: UserDefaults
    private let key = "pisa.mockQueueHistory.v1"

    func load() -> [PlaybackQueueHistoryEntry]? {
        guard let data = defaults.data(forKey: key) else { return nil }
        return (try? JSONDecoder().decode([PlaybackQueueHistoryEntry].self, from: data))?
            .filter { $0.tracks.indices.contains($0.currentIndex) && $0.position.isFinite }
    }

    func save(_ entries: [PlaybackQueueHistoryEntry]) {
        guard let data = try? JSONEncoder().encode(entries) else { return }
        defaults.set(data, forKey: key)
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

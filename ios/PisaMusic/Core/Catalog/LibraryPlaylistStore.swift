import Foundation
import Observation

/// 窗口级模拟本地歌单，新增与移除操作共用于我的页面和歌单详情。
@Observable
final class LibraryPlaylistStore {
    private(set) var created: [MusicCollectionDetail] = []
    private var removed: Set<MusicCollectionReference> = []

    func collections(in catalog: [MusicCollectionSummary]) -> [MusicCollectionSummary] {
        (created.map(\.summary) + catalog).filter { !removed.contains($0.reference) }
    }

    func detail(_ reference: MusicCollectionReference) -> MusicCollectionDetail? {
        created.first { $0.summary.reference == reference }
    }

    @discardableResult
    func create(title: String, tracks: [TrackSummary] = []) -> MusicCollectionSummary? {
        let name = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty else { return nil }
        let summary = MusicCollectionSummary(
            reference: .playlist("local-\(UUID().uuidString)"),
            title: name,
            subtitle: "自建歌单",
            artwork: "DefaultPlaylistCover",
            trackCount: tracks.count
        )
        created.insert(MusicCollectionDetail(summary: summary, tracks: tracks), at: 0)
        return summary
    }

    func remove(_ references: Set<MusicCollectionReference>) {
        removed.formUnion(references)
    }
}

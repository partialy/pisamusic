import Observation

/// 模拟歌单收藏，供同一窗口内的详情和个人曲库共用。
@Observable
final class CollectionFavoritesStore {
    private(set) var favorites: [MusicCollectionSummary] = []

    func contains(_ summary: MusicCollectionSummary) -> Bool {
        favorites.contains { $0.reference == summary.reference }
    }

    func toggle(_ summary: MusicCollectionSummary) {
        if contains(summary) {
            favorites.removeAll { $0.reference == summary.reference }
        } else {
            favorites.insert(summary, at: 0)
        }
    }

    func merged(with playlists: [MusicCollectionSummary]) -> [MusicCollectionSummary] {
        var seen: Set<MusicCollectionReference> = []
        return (playlists + favorites).filter { seen.insert($0.reference).inserted }
    }
}

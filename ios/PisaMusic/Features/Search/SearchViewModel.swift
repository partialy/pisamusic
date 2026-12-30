import Foundation
import Observation

enum SearchScope: String, CaseIterable, Identifiable {
    case all = "综合"
    case tracks = "歌曲"
    case artists = "歌手"
    case albums = "专辑"
    case playlists = "歌单"

    var id: Self { self }
}

@Observable
final class SearchViewModel {
    private let catalog: any MusicCatalogRepository
    var query = ""
    var scope: SearchScope = .all
    private(set) var submittedQuery: String?

    init(catalog: any MusicCatalogRepository) {
        self.catalog = catalog
    }

    var normalizedQuery: String { query.trimmingCharacters(in: .whitespacesAndNewlines) }
    var showsResults: Bool { !normalizedQuery.isEmpty && normalizedQuery == submittedQuery }
    var hotSearches: [String] { catalog.hotSearches }
    var results: MusicSearchResults { catalog.search(normalizedQuery) }

    @discardableResult
    func submit(_ term: String? = nil) -> String? {
        let value = (term ?? query).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !value.isEmpty else { return nil }
        query = value
        submittedQuery = value
        scope = .all
        return value
    }

    func clear() {
        query = ""
        submittedQuery = nil
        scope = .all
    }
}

import Foundation
import Observation

enum SearchScope: String, CaseIterable, Identifiable {
    case tracks = "单曲"
    case playlists = "歌单"
    case artists = "歌手"

    var id: Self { self }
}

@Observable
final class SearchViewModel {
    private let catalog: any MusicCatalogRepository
    var query = ""
    var scope: SearchScope = .tracks
    var source: MusicSearchSource = .kugou {
        didSet {
            if scope == .artists && !source.supportsArtists { scope = .tracks }
        }
    }
    private(set) var submittedQuery: String?

    init(catalog: any MusicCatalogRepository) {
        self.catalog = catalog
    }

    var normalizedQuery: String { query.trimmingCharacters(in: .whitespacesAndNewlines) }
    var showsResults: Bool { !normalizedQuery.isEmpty && normalizedQuery == submittedQuery }
    var hotSearches: [String] { catalog.hotSearches }
    var results: MusicSearchResults { catalog.search(normalizedQuery, source: source) }

    @discardableResult
    func submit(_ term: String? = nil) -> String? {
        let value = (term ?? query).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !value.isEmpty else { return nil }
        query = value
        submittedQuery = value
        scope = .tracks
        return value
    }

    func clear() {
        query = ""
        submittedQuery = nil
        scope = .tracks
    }
}

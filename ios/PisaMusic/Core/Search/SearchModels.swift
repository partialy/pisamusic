import Foundation

enum SearchScope: String, CaseIterable, Identifiable {
    case tracks = "单曲"
    case playlists = "歌单"
    case artists = "歌手"

    var id: Self { self }
}

struct SearchSourceOption: Identifiable {
    let source: MusicSearchSource
    let scopes: [SearchScope]
    var id: MusicSearchSource { source }
}

struct SearchRequest: Hashable {
    let keyword: String
    let source: MusicSearchSource
    let scope: SearchScope
}

struct SearchPage {
    let results: MusicSearchResults
    let nextOffset: Int?

    func appending(_ page: Self) -> Self {
        var results = results
        let oldCount = results.tracks.count + results.playlists.count + results.artists.count
        results.tracks = merging(results.tracks, page.results.tracks)
        results.playlists = merging(results.playlists, page.results.playlists)
        results.artists = merging(results.artists, page.results.artists)
        let newCount = results.tracks.count + results.playlists.count + results.artists.count
        return .init(results: results, nextOffset: newCount > oldCount ? page.nextOffset : nil)
    }

    private func merging<T: Identifiable>(_ old: [T], _ new: [T]) -> [T] {
        var seen = Set(old.map(\.id))
        return old + new.filter { seen.insert($0.id).inserted }
    }
}

protocol MusicSearchLoading {
    func availableSources() async throws -> [SearchSourceOption]
    func hotSearches() async throws -> [String]
    func suggestions(keyword: String) async throws -> [String]
    func search(_ request: SearchRequest, offset: Int) async throws -> SearchPage
    func collectionTracks(_ reference: MusicCollectionReference, offset: Int) async throws -> CatalogTrackPage
}

/// 远程搜索集合沿用类型化详情路由，源 ID 与本地、模拟集合隔离。
struct SearchCollectionKey {
    let source: MusicSource
    let id: String
    let artist: Bool

    init(source: MusicSource, id: String, artist: Bool) {
        self.source = source
        self.id = id
        self.artist = artist
    }

    init?(_ reference: MusicCollectionReference) {
        let key: String
        let artist: Bool
        switch reference {
        case .playlist(let value): key = value; artist = false
        case .artist(let value): key = value; artist = true
        default: return nil
        }
        guard key.hasPrefix("search-") else { return nil }
        let parts = key.dropFirst(7).split(separator: ":", maxSplits: 1)
        guard parts.count == 2, let source = MusicSource(rawValue: String(parts[0])),
              !parts[1].isEmpty else { return nil }
        self.init(source: source, id: String(parts[1]), artist: artist)
    }

    var reference: MusicCollectionReference {
        let key = "search-\(source.rawValue):\(id)"
        return artist ? .artist(key) : .playlist(key)
    }
}

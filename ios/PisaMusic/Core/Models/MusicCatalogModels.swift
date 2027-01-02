import Foundation

enum MusicCollectionReference: Hashable {
    case playlist(String)
    case artist(String)
    case album(title: String, artist: String)
    case daily
    case radar
    case favorites
    case thirdPartyFavorites(ThirdPartyProvider)
    case cloud
    case local
    case downloads
    case history
}

struct MusicCollectionSummary: Identifiable, Hashable {
    let reference: MusicCollectionReference
    let title: String
    let subtitle: String
    let artwork: String
    let trackCount: Int
    var playCount: Int? = nil
    var remoteArtworkURL: URL? = nil
    var syncItemKey: String? = nil
    var syncItemType: String? = nil
    var artworkReference: ArtworkReference? = nil

    var id: MusicCollectionReference { reference }
}

struct MusicCollectionDetail {
    let summary: MusicCollectionSummary
    let tracks: [TrackSummary]
}

extension MusicCollectionDetail {
    static func favorites(_ tracks: [TrackSummary]) -> Self {
        let cover = tracks.first
        return .init(summary: .init(reference: .favorites, title: "我的收藏", subtitle: "\(tracks.count) 首",
                                   artwork: cover?.artwork ?? "FavoritesCover", trackCount: tracks.count,
                                   remoteArtworkURL: cover?.remoteArtworkURL, artworkReference: cover?.artworkReference),
                     tracks: tracks)
    }
}

struct HomeRecommendationFeed {
    let playlists: [MusicCollectionSummary]
    let tracks: [TrackSummary]
    let cloudTracks: [TrackSummary]
}

struct LibraryProfile {
    let name: String
    let signature: String
    let listeningMinutes: Int
    var level: Int = 2
}

struct LibraryCatalog {
    let profile: LibraryProfile
    let favorites: MusicCollectionDetail
    let playlists: [MusicCollectionSummary]
    let local: MusicCollectionDetail
    let downloads: MusicCollectionDetail
    let cloud: MusicCollectionDetail
    let history: MusicCollectionDetail
}

struct MusicSearchResults {
    var tracks: [TrackSummary] = []
    var artists: [MusicCollectionSummary] = []
    var albums: [MusicCollectionSummary] = []
    var playlists: [MusicCollectionSummary] = []
    var suggestions: [String] = []

    var isEmpty: Bool {
        tracks.isEmpty && artists.isEmpty && albums.isEmpty && playlists.isEmpty
    }
}

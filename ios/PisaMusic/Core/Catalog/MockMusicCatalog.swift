import Foundation

struct MockMusicCatalog: MusicCatalogRepository {
    private let tracks = MockMusicCatalogData.tracks

    var hotSearches: [String] { MockMusicCatalogData.hotSearches }

    var home: HomeRecommendationFeed {
        HomeRecommendationFeed(playlists: recommendedPlaylists, tracks: tracks, cloudTracks: cloud.tracks)
    }

    var library: LibraryCatalog {
        LibraryCatalog(
            profile: LibraryProfile(name: "Pisa 听友", signature: "与音乐一起慢慢生活", listeningMinutes: 328),
            favorites: favorites,
            playlists: playlists,
            local: local,
            downloads: downloads,
            cloud: cloud,
            history: history
        )
    }

    func search(_ query: String, source: MusicSearchSource) -> MusicSearchResults {
        let term = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !term.isEmpty else { return MusicSearchResults() }

        func matches(_ text: String) -> Bool { text.localizedCaseInsensitiveContains(term) }

        let songs = tracks.filter { matches($0.title) || matches($0.artist) || matches($0.album) }
            .map { item in
                var track = item
                track.sourceTag = source.sourceBadge.label(compact: true)
                return track
            }
        let artistResults = source.supportsArtists ? artists.filter { matches($0.title) } : []
        let albumResults = albums.filter { matches($0.title) || matches($0.subtitle) }
        let playlistResults = recommendedPlaylists.filter { matches($0.title) || matches($0.subtitle) }
        let suggestions = songs.map(\.title) + artistResults.map(\.title) + albumResults.map(\.title) + playlistResults.map(\.title)
        var seen: Set<String> = []
        return MusicSearchResults(
            tracks: songs,
            artists: artistResults,
            albums: albumResults,
            playlists: playlistResults,
            suggestions: Array(suggestions.filter { seen.insert($0).inserted }.prefix(8))
        )
    }

    func collection(_ reference: MusicCollectionReference) -> MusicCollectionDetail? {
        switch reference {
        case .playlist(let id):
            guard let item = allPlaylistDefinitions.first(where: { $0.id == id }) else { return nil }
            return detail(reference, title: item.title, subtitle: item.description, artwork: item.artwork, tracks: select(item.trackIDs), playCount: item.playCount)
        case .artist(let name):
            let songs = tracks.filter { $0.artist == name }
            guard !songs.isEmpty else { return nil }
            return detail(reference, title: name, subtitle: "歌手 · \(songs.count) 首歌曲", artwork: songs[0].artwork, tracks: songs)
        case .album(let title, let artist):
            let songs = tracks.filter { $0.album == title && $0.artist == artist }
            guard !songs.isEmpty else { return nil }
            return detail(reference, title: title, subtitle: artist, artwork: songs[0].artwork, tracks: songs)
        case .daily: return detail(.daily, title: "每日推荐", subtitle: "今天的好声音", artwork: "HomeCloudFeature", tracks: home.tracks)
        case .radar: return detail(.radar, title: "雷达歌单", subtitle: "同频好歌探索", artwork: "HomeRadarFeature", tracks: select(["mock-05", "mock-08", "mock-03", "mock-06"]))
        case .favorites: return favorites
        case .thirdPartyFavorites(let provider): return thirdPartyFavorites(provider)
        case .cloud: return cloud
        case .local: return local
        case .downloads: return downloads
        case .history: return history
        }
    }

    private var playlists: [MusicCollectionSummary] {
        MockMusicCatalogData.playlistDefinitions.compactMap { collection(.playlist($0.id))?.summary }
    }

    private var allPlaylistDefinitions: [MockMusicCatalogData.PlaylistDefinition] {
        MockMusicCatalogData.playlistDefinitions + MockHomeRecommendationData.playlistDefinitions
    }

    private var recommendedPlaylists: [MusicCollectionSummary] {
        allPlaylistDefinitions.compactMap { collection(.playlist($0.id))?.summary }
    }

    private var artists: [MusicCollectionSummary] {
        var seen: Set<String> = []
        return tracks.filter { seen.insert($0.artist).inserted }.compactMap { collection(.artist($0.artist))?.summary }
    }

    private var albums: [MusicCollectionSummary] {
        var seen: Set<String> = []
        return tracks.filter { seen.insert("\($0.artist)|\($0.album)").inserted }
            .compactMap { collection(.album(title: $0.album, artist: $0.artist))?.summary }
    }

    private var favorites: MusicCollectionDetail {
        detail(.favorites, title: "我的收藏", subtitle: "红心收藏", artwork: "FavoritesCover", tracks: select(["mock-03", "mock-01", "mock-06", "mock-08"]))
    }

    private func thirdPartyFavorites(_ provider: ThirdPartyProvider) -> MusicCollectionDetail? {
        let ids: [String]
        let source: MusicSearchSource
        switch provider {
        case .kg:
            ids = ["mock-02", "mock-03", "mock-05", "mock-06", "mock-01", "mock-08"]
            source = .kugou
        case .wy:
            ids = ["mock-01", "mock-04", "mock-07", "mock-08", "mock-03", "mock-05"]
            source = .netease
        case .qq:
            ids = ["mock-08", "mock-06", "mock-04", "mock-02", "mock-07", "mock-01"]
            source = .qq
        default:
            return nil
        }
        let songs = select(ids).map { item in
            var track = item
            track.sourceTag = source.sourceBadge.label(compact: true)
            return track
        }
        return detail(
            .thirdPartyFavorites(provider),
            title: "\(provider.title)收藏",
            subtitle: "红心收藏 · \(songs.count) 首 · 模拟数据",
            artwork: songs.first?.artwork ?? "FavoritesCover",
            tracks: songs
        )
    }

    private var cloud: MusicCollectionDetail {
        detail(.cloud, title: "云盘音乐", subtitle: "个人云端曲库", artwork: "HomeCloudFeature", tracks: select(["mock-01", "mock-05", "mock-07", "mock-11", "mock-17", "mock-20", "mock-23", "mock-27"]))
    }

    private var local: MusicCollectionDetail {
        detail(.local, title: "本地音乐", subtitle: "设备内音乐", artwork: "DefaultPlaylistCover", tracks: select(["mock-02", "mock-04", "mock-08", "mock-09", "mock-12", "mock-13", "mock-15", "mock-16", "mock-19", "mock-21", "mock-24", "mock-25", "mock-26", "mock-29"]))
    }

    private var downloads: MusicCollectionDetail {
        detail(.downloads, title: "已下载", subtitle: "离线收藏", artwork: "DefaultPlaylistCover", tracks: select(["mock-03", "mock-05"]))
    }

    private var history: MusicCollectionDetail {
        detail(.history, title: "听歌足迹", subtitle: "最近播放", artwork: "HomeRadarFeature", tracks: select(["mock-01", "mock-04", "mock-07", "mock-05"]))
    }

    private func select(_ ids: [String]) -> [TrackSummary] {
        ids.compactMap { id in tracks.first { $0.id == id } }
    }

    private func detail(_ reference: MusicCollectionReference, title: String, subtitle: String, artwork: String, tracks: [TrackSummary], playCount: Int? = nil) -> MusicCollectionDetail {
        MusicCollectionDetail(summary: MusicCollectionSummary(reference: reference, title: title, subtitle: subtitle, artwork: artwork, trackCount: tracks.count, playCount: playCount), tracks: tracks)
    }
}

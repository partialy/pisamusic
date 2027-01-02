import SwiftUI

struct HomePublicPlaylistDirectory: View {
    let title: String
    let home: HomeCatalogStore
    let onClose: (() -> Void)?
    @Environment(\.bootstrapStore) private var bootstrapStore

    var body: some View {
        Group {
            if let playlists = home.playlists.value {
                PlaylistDirectoryView(title: title, collections: playlists, onClose: onClose)
            } else {
                CatalogLoadFeedback(title: title, failed: home.playlists.failed) {
                    await home.loadPlaylists(force: true)
                }
                .pisaDetailNavigation(title: title, onClose: onClose)
            }
        }
        .task(id: bootstrapStore?.homeCatalogRoutingKey) {
            home.updateRouting(bootstrapStore?.homeCatalogRoutingKey)
            await home.loadPlaylists()
        }
    }
}

struct HomeRemoteCollectionView: View {
    let summary: MusicCollectionSummary
    let home: HomeCatalogStore
    let onClose: (() -> Void)?
    @State private var playlist = CatalogResource<CatalogTrackPage>()
    @Environment(\.bootstrapStore) private var bootstrapStore

    static let dailySummary = MusicCollectionSummary(
        reference: .daily, title: "每日推荐", subtitle: "今日歌曲推荐", artwork: "HomeCloudFeature", trackCount: 0)

    static func supports(_ reference: MusicCollectionReference) -> Bool {
        switch reference {
        case .daily: true
        case .playlist: HomePlaylistSource.parse(reference) != nil
        default: false
        }
    }

    var body: some View {
        Group {
            switch summary.reference {
            case .daily:
                Group {
                    if let tracks = home.songs.value {
                        MusicCollectionView(detail: .init(summary: summary, tracks: tracks), onClose: onClose)
                    } else {
                        CatalogLoadFeedback(title: summary.title, failed: home.songs.failed) { await home.loadSongs(force: true) }
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                            .pisaDetailNavigation(title: summary.title, onClose: onClose)
                    }
                }
                .task(id: bootstrapStore?.homeCatalogRoutingKey) {
                    home.updateRouting(bootstrapStore?.homeCatalogRoutingKey)
                    await home.loadSongs()
                }
            default:
                if let target = HomePlaylistSource.parse(summary.reference) {
                    PagedMusicCollectionView(summary: summary, resource: playlist, onClose: onClose, load: { force in
                        await playlist.load(force: force) { try await home.repository.playlistTracks(source: target.source, id: target.id, offset: 0) }
                    }, loadNext: {
                        await playlist.loadNext { try await home.repository.playlistTracks(source: target.source, id: target.id, offset: $0) }
                    })
                }
            }
        }
    }
}

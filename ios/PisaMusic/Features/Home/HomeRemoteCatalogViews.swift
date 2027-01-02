import SwiftUI

struct HomeCatalogFeedback: View {
    let title: String
    let failed: Bool
    let retry: () async -> Void

    var body: some View {
        if failed {
            ContentUnavailableView {
                Label("\(title)加载失败", systemImage: "exclamationmark.circle")
            } actions: {
                Button("重试") { Task { await retry() } }.buttonStyle(.bordered)
            }
        } else {
            ProgressView("正在加载\(title)…")
                .frame(maxWidth: .infinity, minHeight: 80)
        }
    }
}

struct HomePublicPlaylistDirectory: View {
    let title: String
    let home: HomeCatalogStore
    let onClose: (() -> Void)?

    var body: some View {
        Group {
            if let playlists = home.playlists.value {
                PlaylistDirectoryView(title: title, collections: playlists, onClose: onClose)
            } else {
                HomeCatalogFeedback(title: title, failed: home.playlists.failed) {
                    await home.loadPlaylists(force: true)
                }
                .pisaDetailNavigation(title: title, onClose: onClose)
            }
        }
        .task { await home.loadPlaylists() }
    }
}

struct HomeRemoteCollectionView: View {
    let summary: MusicCollectionSummary
    let home: HomeCatalogStore
    let onClose: (() -> Void)?
    @State private var playlist = HomeCatalogResource<HomeTrackPage>()

    static let dailySummary = MusicCollectionSummary(
        reference: .daily, title: "每日推荐", subtitle: "今日歌曲推荐", artwork: "HomeCloudFeature", trackCount: 0)
    static let cloudSummary = MusicCollectionSummary(
        reference: .cloud, title: "云盘音乐", subtitle: "公共云盘曲库", artwork: "HomeCloudFeature", trackCount: 0)

    static func supports(_ reference: MusicCollectionReference) -> Bool {
        switch reference {
        case .daily, .cloud: true
        case .playlist: HomePlaylistSource.parse(reference) != nil
        default: false
        }
    }

    var body: some View {
        Group {
            switch summary.reference {
            case .daily:
                if let tracks = home.songs.value { collection(tracks) }
                else { feedback(failed: home.songs.failed) { await home.loadSongs(force: true) } }
            case .cloud:
                paginated(resource: home.cloud, load: { await home.loadCloud(force: true) }, more: home.loadMoreCloud)
            default:
                if let target = HomePlaylistSource.parse(summary.reference) {
                    paginated(
                        resource: playlist,
                        load: { await loadPlaylist(source: target.source, id: target.id, force: true) },
                        more: { await loadPlaylistPage(source: target.source, id: target.id) }
                    )
                }
            }
        }
        .task(id: summary.reference) {
            switch summary.reference {
            case .daily: await home.loadSongs()
            case .cloud: await home.loadCloud()
            default:
                if let target = HomePlaylistSource.parse(summary.reference) {
                    await loadPlaylist(source: target.source, id: target.id)
                }
            }
        }
    }

    private func paginated(
        resource: HomeCatalogResource<HomeTrackPage>, load: @escaping () async -> Void, more: @escaping () async -> Void
    ) -> some View {
        Group {
            if let page = resource.value {
                let next = page.nextOffset.map {
                    TrackListNextPage(offset: $0, isLoading: resource.isLoading, failed: resource.failed, load: more)
                }
                collection(page.tracks, nextPage: next)
            } else {
                feedback(failed: resource.failed, retry: load)
            }
        }
    }

    private func collection(_ tracks: [TrackSummary], nextPage: TrackListNextPage? = nil) -> some View {
        MusicCollectionView(detail: .init(summary: summary, tracks: tracks), onClose: onClose, nextPage: nextPage)
    }

    private func feedback(failed: Bool, retry: @escaping () async -> Void) -> some View {
        HomeCatalogFeedback(title: summary.title, failed: failed, retry: retry)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .pisaDetailNavigation(title: summary.title, onClose: onClose)
    }

    private func loadPlaylist(source: HomePlaylistSource, id: String, force: Bool = false) async {
        await playlist.load(force: force) {
            try await home.repository.playlistTracks(source: source, id: id, offset: 0)
        }
    }

    private func loadPlaylistPage(source: HomePlaylistSource, id: String) async {
        guard let page = playlist.value, let offset = page.nextOffset else { return }
        await playlist.load(force: true) {
            try await page.appending(home.repository.playlistTracks(source: source, id: id, offset: offset))
        }
    }
}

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

struct HomeLoadMore: View {
    let isLoading: Bool
    let failed: Bool
    let load: () async -> Void

    var body: some View {
        if isLoading {
            ProgressView("正在加载…").padding(.vertical, 12)
        } else {
            Button(failed ? "重试加载更多" : "加载更多") { Task { await load() } }
                .buttonStyle(.bordered)
                .padding(.vertical, 8)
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
        case .playlist(let id): id.hasPrefix("home-wy:")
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
            case .playlist(let key):
                let id = String(key.dropFirst("home-wy:".count))
                paginated(
                    resource: playlist,
                    load: { await loadPlaylist(id: id, force: true) },
                    more: { await loadPlaylistPage(id: id) })
            default: EmptyView()
            }
        }
        .task(id: summary.reference) {
            switch summary.reference {
            case .daily: await home.loadSongs()
            case .cloud: await home.loadCloud()
            case .playlist(let key): await loadPlaylist(id: String(key.dropFirst("home-wy:".count)))
            default: break
            }
        }
    }

    private func paginated(
        resource: HomeCatalogResource<HomeTrackPage>, load: @escaping () async -> Void, more: @escaping () async -> Void
    ) -> some View {
        Group {
            if let page = resource.value {
                collection(page.tracks)
                    .safeAreaInset(edge: .bottom, spacing: 0) {
                        if page.nextOffset != nil {
                            HomeLoadMore(isLoading: resource.isLoading, failed: resource.failed, load: more)
                                .frame(maxWidth: .infinity)
                                .background(PisaTheme.canvas)
                        }
                    }
            } else {
                feedback(failed: resource.failed, retry: load)
            }
        }
    }

    private func collection(_ tracks: [TrackSummary]) -> some View {
        MusicCollectionView(detail: .init(summary: summary, tracks: tracks), onClose: onClose)
    }

    private func feedback(failed: Bool, retry: @escaping () async -> Void) -> some View {
        HomeCatalogFeedback(title: summary.title, failed: failed, retry: retry)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .pisaDetailNavigation(title: summary.title, onClose: onClose)
    }

    private func loadPlaylist(id: String, force: Bool = false) async {
        await playlist.load(force: force) { try await home.repository.playlistTracks(id: id, offset: 0) }
    }

    private func loadPlaylistPage(id: String) async {
        guard let page = playlist.value, let offset = page.nextOffset else { return }
        await playlist.load(force: true) {
            try await page.appending(home.repository.playlistTracks(id: id, offset: offset))
        }
    }
}

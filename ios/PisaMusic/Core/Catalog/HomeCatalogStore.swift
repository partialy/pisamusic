import Foundation
import Observation

@Observable
final class HomeCatalogResource<Value> {
    private var contents: Value?
    private var expiresAt: Date?
    private(set) var isLoading = false
    private(set) var failed = false
    @ObservationIgnored private var pending: Task<Void, Never>?
    @ObservationIgnored private var pendingExpiration: Date?
    @ObservationIgnored private var requestID = UUID()

    var value: Value? {
        if let expiresAt, Date() >= expiresAt { return nil }
        return contents
    }

    /// 请求属于窗口级资源，切换栏目时可继续完成。新日期作废旧日期的响应。
    func load(force: Bool = false, expiresAt: Date? = nil, operation: @escaping () async throws -> Value) async {
        if let pending, pendingExpiration == expiresAt {
            await pending.value
            return
        }
        guard force || value == nil else { return }
        pending?.cancel()
        let id = UUID()
        requestID = id
        pendingExpiration = expiresAt
        isLoading = true
        failed = false
        let task = Task { [weak self] in
            defer {
                if let self, requestID == id {
                    pending = nil
                    isLoading = false
                }
            }
            do {
                let result = try await operation()
                guard let self, requestID == id, !Task.isCancelled else { return }
                guard expiresAt.map({ Date() < $0 }) ?? true else { return }
                contents = result
                self.expiresAt = expiresAt
            } catch {
                if let self, requestID == id, !Task.isCancelled { failed = true }
            }
        }
        pending = task
        await task.value
    }
}

@Observable
final class HomeCatalogStore {
    let songs = HomeCatalogResource<[TrackSummary]>()
    let playlists = HomeCatalogResource<[MusicCollectionSummary]>()
    let cloud = HomeCatalogResource<HomeTrackPage>()
    let repository: any HomeCatalogLoading

    init(repository: any HomeCatalogLoading) { self.repository = repository }

    func loadRecommendations(force: Bool = false) async {
        async let songLoad: Void = loadSongs(force: force)
        async let playlistLoad: Void = loadPlaylists(force: force)
        _ = await (songLoad, playlistLoad)
    }

    func loadSongs(force: Bool = false) async {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Shanghai") ?? .gmt
        let deadline = calendar.dateInterval(of: .day, for: .now)?.end
        await songs.load(force: force, expiresAt: deadline) { [repository] in
            try await repository.recommendedTracks()
        }
    }

    func loadPlaylists(force: Bool = false) async {
        await playlists.load(force: force) { [repository] in try await repository.recommendedPlaylists() }
    }

    func loadCloud(force: Bool = false) async {
        await cloud.load(force: force) { [repository] in try await repository.cloudTracks(offset: 0) }
    }

    func loadMoreCloud() async {
        guard let page = cloud.value, let offset = page.nextOffset else { return }
        await cloud.load(force: true) { [repository] in
            try await page.appending(repository.cloudTracks(offset: offset))
        }
    }
}

extension HomeTrackPage {
    func appending(_ next: Self) -> Self {
        var seen = Set(tracks.map(\.id))
        let added = next.tracks.filter { seen.insert($0.id).inserted }
        return .init(tracks: tracks + added, total: next.total ?? total, nextOffset: added.isEmpty ? nil : next.nextOffset)
    }
}

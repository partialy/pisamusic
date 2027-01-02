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

    /// 请求属于窗口级资源，切换栏目时可继续完成。新日期或强制刷新作废旧响应。
    func load(force: Bool = false, expiresAt: Date? = nil, operation: @escaping () async throws -> Value) async {
        if !force, let pending, pendingExpiration == expiresAt {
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
    static let topCardIDs = [3, 4, 5, 6]
    private static let shanghaiCalendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Shanghai") ?? .gmt
        return calendar
    }()

    let songs = HomeCatalogResource<[TrackSummary]>()
    let playlists = HomeCatalogResource<[MusicCollectionSummary]>()
    let cloud = HomeCatalogResource<HomeTrackPage>()
    private(set) var topCards: [HomeTopCardSection] = HomeCatalogStore.topCardIDs.map { HomeTopCardSection(cardID: $0) }
    let repository: any HomeCatalogLoading

    @ObservationIgnored private var topCardsTask: Task<Void, Never>?
    @ObservationIgnored private var topCardsExpiresAt: Date?
    @ObservationIgnored private var topCardsRequestID = UUID()

    init(repository: any HomeCatalogLoading) {
        self.repository = repository
    }

    /// 先并行等待主推荐歌单和今日歌曲，随后异步渐进加载 TopCard 3–6，避免阻塞下拉刷新收起。
    func loadRecommendations(force: Bool = false) async {
        async let songLoad: Void = loadSongs(force: force)
        async let playlistLoad: Void = loadPlaylists(force: force)
        _ = await (songLoad, playlistLoad)
        let allFailed = songs.failed && playlists.failed && songs.value == nil && playlists.value == nil
        if !allFailed {
            startTopCards(force: force)
        }
    }

    func loadSongs(force: Bool = false) async {
        let deadline = Self.shanghaiDayEnd()
        await songs.load(force: force, expiresAt: deadline) { [repository] in
            try await repository.recommendedTracks()
        }
    }

    func loadPlaylists(force: Bool = false) async {
        await playlists.load(force: force) { [repository] in try await repository.recommendedPlaylists() }
    }

    func startTopCards(force: Bool = false) {
        let deadline = Self.shanghaiDayEnd()
        let isExpired = topCardsExpiresAt.map { Date() >= $0 } ?? true
        if !force, !isExpired {
            if topCardsTask != nil || topCards.allSatisfy(\.isLoaded) { return }
        }
        topCardsTask?.cancel()
        let requestID = UUID()
        topCardsRequestID = requestID
        topCardsExpiresAt = deadline
        if force || isExpired {
            topCards = Self.topCardIDs.map { HomeTopCardSection(cardID: $0) }
        }
        topCardsTask = Task { [weak self] in
            defer {
                if let self, self.topCardsRequestID == requestID {
                    self.topCardsTask = nil
                }
            }
            guard let self else { return }
            for cardID in Self.topCardIDs {
                guard !Task.isCancelled, self.topCardsRequestID == requestID else { return }
                if let current = self.topCards.first(where: { $0.cardID == cardID }), current.isLoaded {
                    continue
                }
                self.updateTopCard(cardID) { $0.isLoading = true }
                do {
                    let section = try await self.repository.topCardSection(cardID: cardID)
                    guard !Task.isCancelled, self.topCardsRequestID == requestID else { return }
                    guard deadline.map({ Date() < $0 }) ?? true else { return }
                    if let section, !section.tracks.isEmpty, !section.title.isEmpty {
                        self.updateTopCard(cardID) { $0 = section }
                    } else {
                        self.updateTopCard(cardID) {
                            $0.isLoading = false
                            $0.isLoaded = true
                            $0.tracks = []
                        }
                    }
                } catch {
                    guard !Task.isCancelled, self.topCardsRequestID == requestID else { return }
                    self.updateTopCard(cardID) {
                        $0.isLoading = false
                        $0.isLoaded = true
                        $0.tracks = []
                    }
                }
            }
        }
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

    private func updateTopCard(_ cardID: Int, _ mutate: (inout HomeTopCardSection) -> Void) {
        guard let index = topCards.firstIndex(where: { $0.cardID == cardID }) else { return }
        mutate(&topCards[index])
    }

    private static func shanghaiDayEnd() -> Date? {
        shanghaiCalendar.dateInterval(of: .day, for: .now)?.end
    }
}

extension HomeTrackPage {
    func appending(_ next: Self) -> Self {
        var seen = Set(tracks.map(\.id))
        let added = next.tracks.filter { seen.insert($0.id).inserted }
        return .init(tracks: tracks + added, total: next.total ?? total, nextOffset: added.isEmpty ? nil : next.nextOffset)
    }
}

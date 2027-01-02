import Foundation
import Observation

@Observable
final class HomeCatalogStore {
    static let topCardIDs = [3, 4, 5, 6]
    private static let shanghaiCalendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Shanghai") ?? .gmt
        return calendar
    }()

    let songs = CatalogResource<[TrackSummary]>()
    let playlists = CatalogResource<[MusicCollectionSummary]>()
    let cloud = CatalogResource<CatalogTrackPage>()
    private(set) var topCards: [HomeTopCardSection] = HomeCatalogStore.topCardIDs.map { HomeTopCardSection(cardID: $0) }
    let repository: any HomeCatalogLoading

    @ObservationIgnored private var routing: CatalogRoutingKey?
    @ObservationIgnored private var topCardsTask: Task<Void, Never>?
    @ObservationIgnored private var topCardsExpiresAt: Date?
    @ObservationIgnored private var topCardsRequestID = UUID()

    init(repository: any HomeCatalogLoading) {
        self.repository = repository
    }

    func updateRouting(_ next: CatalogRoutingKey?) {
        guard let next, next != routing else { return }
        defer { routing = next }
        guard routing != nil else { return }
        songs.invalidate(); playlists.invalidate()
        topCardsTask?.cancel(); topCardsTask = nil
        topCardsRequestID = UUID(); topCardsExpiresAt = nil
        topCards = Self.topCardIDs.map { HomeTopCardSection(cardID: $0) }
    }

    /// 先并行等待主推荐歌单和今日歌曲，随后异步渐进加载 TopCard 3–6，避免阻塞下拉刷新收起。
    func loadRecommendations(force: Bool = false) async {
        let currentRouting = routing
        async let songLoad: Void = loadSongs(force: force)
        async let playlistLoad: Void = loadPlaylists(force: force)
        _ = await (songLoad, playlistLoad)
        guard currentRouting == routing else { return }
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
        if !isExpired, topCardsTask != nil { return }
        if !force, !isExpired, topCards.allSatisfy(\.isLoaded) { return }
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
            // 两个区块一组并发，避免较慢单源请求阻塞所有后续推荐。
            for index in stride(from: 0, to: Self.topCardIDs.count, by: 2) {
                guard !Task.isCancelled, self.topCardsRequestID == requestID else { return }
                async let first: Void = self.loadTopCard(Self.topCardIDs[index], requestID: requestID, deadline: deadline)
                if Self.topCardIDs.indices.contains(index + 1) {
                    async let second: Void = self.loadTopCard(Self.topCardIDs[index + 1], requestID: requestID, deadline: deadline)
                    _ = await (first, second)
                } else { await first }
            }
        }
    }

    private func loadTopCard(_ cardID: Int, requestID: UUID, deadline: Date?) async {
        guard !Task.isCancelled, topCardsRequestID == requestID,
              topCards.first(where: { $0.cardID == cardID })?.isLoaded != true else { return }
        updateTopCard(cardID) { $0.isLoading = true }
        do {
            let section = try await repository.topCardSection(cardID: cardID)
            guard !Task.isCancelled, topCardsRequestID == requestID, deadline.map({ Date() < $0 }) ?? true else { return }
            if let section, !section.tracks.isEmpty, !section.title.isEmpty {
                updateTopCard(cardID) { $0 = section }
            } else {
                updateTopCard(cardID) { $0.isLoading = false; $0.isLoaded = true; $0.tracks = [] }
            }
        } catch {
            guard !Task.isCancelled, topCardsRequestID == requestID else { return }
            // 失败保留未完成状态，下次进入推荐或主动刷新可重试。
            updateTopCard(cardID) { $0.isLoading = false; $0.isLoaded = false }
        }
    }

    func loadCloud(force: Bool = false) async {
        await cloud.load(force: force) { [repository] in try await repository.cloudTracks(offset: 0) }
    }

    func loadMoreCloud() async {
        await cloud.loadNext { [repository] offset in try await repository.cloudTracks(offset: offset) }
    }

    private func updateTopCard(_ cardID: Int, _ mutate: (inout HomeTopCardSection) -> Void) {
        guard let index = topCards.firstIndex(where: { $0.cardID == cardID }) else { return }
        mutate(&topCards[index])
    }

    private static func shanghaiDayEnd() -> Date? {
        shanghaiCalendar.dateInterval(of: .day, for: .now)?.end
    }
}

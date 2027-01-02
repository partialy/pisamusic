import Foundation
import Observation

/// 曲库摘要按登录身份隔离；公共近期歌曲与浏览页复用同一仓库。
@Observable
final class CloudMusicStore {
    let repository: CloudMusicRepository
    let recent = CatalogResource<CatalogTrackPage>()
    private let summary = CatalogResource<CloudMusicSummary>()
    private var summaryIdentity: Int?

    init(repository: CloudMusicRepository) { self.repository = repository }

    func overview(for identity: PlaybackIdentity) -> CloudMusicSummary? {
        guard summaryIdentity == identity.generation else { return nil }
        return summary.value
    }

    func loadOverview(identity: PlaybackIdentity, force: Bool = false) async {
        if summaryIdentity != identity.generation {
            summary.invalidate()
            summaryIdentity = identity.generation
        }
        async let stats: Void = summary.load(force: force) { [repository] in try await repository.summary(token: identity.token) }
        async let songs: Void = recent.load(force: force) { [repository] in try await repository.search(limit: 5) }
        _ = await (stats, songs)
    }
}

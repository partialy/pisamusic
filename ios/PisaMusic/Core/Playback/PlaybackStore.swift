import Foundation
import Observation

/// 应用级播放状态。页面只发出命令，统一从服务获取快照。
@Observable
final class PlaybackStore {
    @ObservationIgnored private var service: any PlaybackService
    // 服务在命令调用期间可能同步发布快照，回调不能再次读取正在原地修改的 existential。
    let isNative: Bool
    @ObservationIgnored private let qualityRepository: (any SongQualityLoading)?
    @ObservationIgnored private let bootstrapStore: AppBootstrapStore?
    private var presentationSnapshot: PlaybackSnapshot
    @ObservationIgnored private var clockSnapshot: PlaybackSnapshot
    private(set) var volume: Double
    private(set) var guestPlaybackQuota: PlaybackFailure?
    var snapshot: PlaybackSnapshot {
        _ = presentationSnapshot.clockRevision
        return clockSnapshot
    }
    private var accountLibrary: AccountLibraryStore?
    @ObservationIgnored private var favoriteFeedback: ((String, Bool) -> Void)?
    @ObservationIgnored private var playbackFeedback: ((String, Bool) -> Void)?
    @ObservationIgnored private var announcedTrackID: String?

    init(service: any PlaybackService, qualityRepository: (any SongQualityLoading)? = nil, bootstrapStore: AppBootstrapStore? = nil) {
        self.qualityRepository = qualityRepository
        self.bootstrapStore = bootstrapStore
        self.service = service
        isNative = service.isNative
        let initial = service.snapshot
        presentationSnapshot = initial
        clockSnapshot = initial
        volume = initial.volume
        guestPlaybackQuota = Self.guestQuota(from: initial)
        announcedTrackID = initial.isPlaying ? initial.currentTrack?.id : nil
        self.service.observe { [weak self] snapshot in
            guard let self else { return }
            let newFailure = snapshot.failure.flatMap { $0.id != self.snapshot.failure?.id ? $0 : nil }
            self.accept(snapshot)
            if let newFailure, newFailure.kind != .guestPlaybackQuotaExceeded {
                self.playbackFeedback?(newFailure.message, false)
            }
        }
    }

    private func accept(_ next: PlaybackSnapshot) {
        clockSnapshot = next
        let quota = Self.guestQuota(from: next)
        if guestPlaybackQuota != quota { guestPlaybackQuota = quota }
        if volume != next.volume { volume = next.volume }
        if !isNative || !presentationSnapshot.presentationEquals(next) { presentationSnapshot = next }
        if let track = next.currentTrack {
            if next.isPlaying, announcedTrackID != track.id {
                announcedTrackID = track.id
                playbackFeedback?("正在播放「\(track.title)」", true)
            }
        } else {
            announcedTrackID = nil
        }
    }

    private static func guestQuota(from snapshot: PlaybackSnapshot) -> PlaybackFailure? {
        guard let failure = snapshot.failure, failure.kind == .guestPlaybackQuotaExceeded else { return nil }
        return failure
    }

    var currentTrack: TrackSummary? { snapshot.currentTrack }
    var lyricState: PlaybackLyricState { snapshot.lyricState }
    var playbackSessionID: UUID? { snapshot.playbackSessionID }
    var currentLyrics: [LyricLine] {
        isNative ? (lyricState.document?.lines ?? []) : (currentTrack?.lyrics ?? [])
    }
    var currentIndex: Int { snapshot.index ?? 0 }
    var queue: [TrackSummary] { snapshot.queue }
    var queueID: UUID { snapshot.queueID }
    var queueHistory: [PlaybackQueueHistoryEntry] { snapshot.queueHistory }
    var isPlaying: Bool { snapshot.isPlaying }
    var wantsPlayback: Bool { snapshot.wantsPlayback }
    var isBuffering: Bool { snapshot.isBuffering }
    var playbackFailure: PlaybackFailure? { snapshot.failure }
    var effectiveQualityKey: String? { snapshot.effectiveQualityKey }
    var qualityBadgeText: String {
        if let key = effectiveQualityKey { return PlaybackQualityRouter.badge(key, label: snapshot.effectiveQualityLabel) }
        return isNative ? "音质" : selectedQuality.badgeText
    }
    var isSwitchingQuality: Bool { snapshot.isSwitchingQuality }
    var requestedQualityKey: String? { snapshot.requestedQualityKey }
    var qualityQueryID: String {
        "\(currentTrack?.id ?? "")|\(accountLibrary?.playbackIdentity.generation ?? 0)"
    }
    func songQualities(for track: TrackSummary) async throws -> SongQualityCatalog {
        guard let qualityRepository else { return .init(options: []) }
        let identity = accountLibrary?.playbackIdentity ?? .init()
        let result = try await qualityRepository.qualities(for: track, identity: identity)
        try Task.checkCancellation()
        let active = accountLibrary?.playbackIdentity ?? .init()
        guard currentTrack?.id == track.id, active.userID == identity.userID, active.generation == identity.generation else { throw CancellationError() }
        return result
    }
    var canTogglePlayback: Bool { currentTrack != nil }
    var canPlayNext: Bool { queue.count > 1 }
    var playMode: PlayMode { snapshot.playMode }
    var selectedQuality: AudioQualityOption { snapshot.selectedQuality }
    var tuning: PlaybackTuning { snapshot.tuning }
    var sleepTimerMinutes: Int? { snapshot.sleepTimerMinutes }
    var flowBackgroundConfig: FlowBackgroundConfig { snapshot.flowBackgroundConfig }
    var lastSwitchDirection: TrackSwitchDirection { snapshot.lastSwitchDirection }
    var switchRevision: Int { snapshot.switchRevision }

    func configureAccountLibrary(_ library: AccountLibraryStore, playbackFeedback: ((String, Bool) -> Void)? = nil, feedback: ((String, Bool) -> Void)? = nil) {
        accountLibrary = library
        favoriteFeedback = feedback
        self.playbackFeedback = playbackFeedback
        service.configureIdentity { [weak library] in library?.playbackIdentity ?? .init() }
        accept(service.snapshot)
    }

    func usesAccountFavorites(for track: TrackSummary?) -> Bool { accountLibrary?.isActive == true && track?.favoriteSyncKey != nil }

    func isFavorite(_ track: TrackSummary?) -> Bool {
        guard let track else { return false }
        if usesAccountFavorites(for: track) { return accountLibrary?.contains(track) == true }
        return snapshot.favoriteTrackIDs.contains(track.id)
    }

    func position(at date: Date = Date()) -> TimeInterval {
        _ = snapshot.clockRevision
        return clockSnapshot.position(at: date)
    }

    func play(_ track: TrackSummary, queue: [TrackSummary], queueTitle: String? = nil) {
        service.play(track, queue: queue, queueTitle: queueTitle)
        accept(service.snapshot)
    }

    func selectTrack(at index: Int) {
        service.selectTrack(at: index)
        accept(service.snapshot)
    }

    func retryLyrics() {
        service.retryLyrics()
        accept(service.snapshot)
    }

    func togglePlayback() {
        service.togglePlayback()
        accept(service.snapshot)
    }

    func playNext() {
        service.skip(by: 1)
        accept(service.snapshot)
    }

    func playPrevious() {
        service.skip(by: -1)
        accept(service.snapshot)
    }

    func seek(to position: TimeInterval) {
        service.seek(to: position)
        accept(service.snapshot)
    }

    func canPlay(_ track: TrackSummary) -> Bool {
        guard track.playable != false else { return false }
        if track.isLocalMusic { return true }
        guard let source = track.syncSource, let config = bootstrapStore?.configuration else { return true }
        return config.supports(source: source, capability: "play")
    }

    @discardableResult
    func appendToQueue(_ tracks: [TrackSummary]) -> TrackAddResult {
        let available = tracks.filter { canPlay($0) }
        var result = service.appendToQueue(available)
        result.unavailable += tracks.count - available.count
        if result.added > 0 { accept(service.snapshot) }
        return result
    }

    func canEnqueueNext(_ track: TrackSummary) -> Bool {
        canPlay(track) && track.id != currentTrack?.id
    }

    @discardableResult
    func enqueueNext(_ track: TrackSummary) -> Bool { enqueueNext([track]) }

    /// 一次批量更新、有序去重，并仅提交一次队列持久化。
    @discardableResult
    func enqueueNext(_ tracks: [TrackSummary]) -> Bool {
        let currentID = currentTrack?.id
        let available = tracks.filter { $0.id != currentID && canPlay($0) }
        guard service.enqueueNext(available) else { return false }
        accept(service.snapshot)
        return true
    }

    func moveQueueTracks(from offsets: IndexSet, to destination: Int) {
        service.moveQueueTracks(from: offsets, to: destination)
        accept(service.snapshot)
    }

    func restoreQueueHistory(id: UUID) {
        service.restoreQueueHistory(id: id)
        accept(service.snapshot)
    }

    func togglePlayMode() {
        service.togglePlayMode()
        accept(service.snapshot)
    }

    func toggleFavoriteCurrent() {
        guard let track = currentTrack else { return }
        toggleFavorite(track)
    }

    func canToggleFavorite(_ track: TrackSummary?) -> Bool {
        guard let track else { return false }
        if !track.isLocalMusic, let source = track.syncSource, let configuration = bootstrapStore?.configuration,
           !configuration.supports(source: source, capability: "favorite") { return false }
        guard usesAccountFavorites(for: track), let library = accountLibrary else { return true }
        return library.current != nil && !library.isMutating
    }

    func toggleFavorite(_ track: TrackSummary) {
        guard canToggleFavorite(track) else { return }
        if usesAccountFavorites(for: track), let library = accountLibrary {
            let enabled = !library.contains(track)
            syncFavorites([track], enabled: enabled, library: library)
            return
        }
        service.toggleFavorite(track.id)
        accept(service.snapshot)
        favoriteFeedback?(isFavorite(track) ? "已加入收藏" : "已取消收藏", true)
    }

    func favoriteAll(_ tracks: [TrackSummary]) {
        let available = tracks.filter { canToggleFavorite($0) }
        if let library = accountLibrary, library.isActive {
            let actual = available.filter { usesAccountFavorites(for: $0) }
            if !actual.isEmpty { syncFavorites(actual, enabled: true, library: library) }
        }
        var seen = snapshot.favoriteTrackIDs
        for track in available where !usesAccountFavorites(for: track) && seen.insert(track.id).inserted {
            service.toggleFavorite(track.id)
        }
        accept(service.snapshot)
    }

    private func syncFavorites(_ tracks: [TrackSummary], enabled: Bool, library: AccountLibraryStore) {
        Task {
            do {
                try await library.setFavorites(tracks, enabled: enabled)
                favoriteFeedback?(enabled ? "收藏已同步" : "已取消收藏", true)
            } catch is CancellationError {} catch { favoriteFeedback?(error.localizedDescription, false) }
        }
    }

    func selectQuality(key: String) {
        service.selectQuality(key: key)
        accept(service.snapshot)
    }

    func selectQuality(_ option: AudioQualityOption) {
        service.selectQuality(option)
        accept(service.snapshot)
    }

    func updateTuning(_ tuning: PlaybackTuning) {
        service.updateTuning(tuning)
        accept(service.snapshot)
    }

    func setSleepTimer(_ minutes: Int?) {
        service.setSleepTimer(minutes)
        accept(service.snapshot)
    }

    func setVolume(_ volume: Double) {
        service.setVolume(volume)
        accept(service.snapshot)
    }

    func updateFlowBackgroundConfig(_ config: FlowBackgroundConfig) {
        service.updateFlowBackgroundConfig(config)
        accept(service.snapshot)
    }

    static func mock(tracks: [TrackSummary] = MockMusicCatalogData.tracks, startsPlaying: Bool = true, persistsQueueHistory: Bool = false) -> PlaybackStore {
        let repository = persistsQueueHistory ? MockQueueHistoryRepository() : nil
        return PlaybackStore(service: MockPlaybackService(tracks: tracks, startsPlaying: startsPlaying, historyRepository: repository))
    }
}

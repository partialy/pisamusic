import Foundation
import Observation

/// 应用级播放状态。页面只发出命令，统一从服务获取快照。
@Observable
final class PlaybackStore {
    @ObservationIgnored private var service: any PlaybackService
    private(set) var snapshot: PlaybackSnapshot

    init(service: any PlaybackService) {
        self.service = service
        snapshot = service.snapshot
    }

    var currentTrack: TrackSummary? { snapshot.currentTrack }
    var currentIndex: Int { snapshot.index ?? 0 }
    var queue: [TrackSummary] { snapshot.queue }
    var queueID: UUID { snapshot.queueID }
    var queueHistory: [PlaybackQueueHistoryEntry] { snapshot.queueHistory }
    var isPlaying: Bool { snapshot.isPlaying }
    var canTogglePlayback: Bool { currentTrack != nil }
    var canPlayNext: Bool { queue.count > 1 }
    var playMode: PlayMode { snapshot.playMode }
    var selectedQuality: AudioQualityOption { snapshot.selectedQuality }
    var tuning: PlaybackTuning { snapshot.tuning }
    var sleepTimerMinutes: Int? { snapshot.sleepTimerMinutes }
    var volume: Double { snapshot.volume }
    var flowBackgroundConfig: FlowBackgroundConfig { snapshot.flowBackgroundConfig }
    var lastSwitchDirection: TrackSwitchDirection { snapshot.lastSwitchDirection }
    var switchRevision: Int { snapshot.switchRevision }

    func isFavorite(_ track: TrackSummary?) -> Bool {
        guard let track else { return false }
        return snapshot.favoriteTrackIDs.contains(track.id)
    }

    func position(at date: Date = Date()) -> TimeInterval {
        snapshot.position(at: date)
    }

    func play(_ track: TrackSummary, queue: [TrackSummary], queueTitle: String? = nil) {
        service.play(track, queue: queue, queueTitle: queueTitle)
        snapshot = service.snapshot
    }

    func selectTrack(at index: Int) {
        service.selectTrack(at: index)
        snapshot = service.snapshot
    }

    func togglePlayback() {
        service.togglePlayback()
        snapshot = service.snapshot
    }

    func playNext() {
        service.skip(by: 1)
        snapshot = service.snapshot
    }

    func playPrevious() {
        service.skip(by: -1)
        snapshot = service.snapshot
    }

    func seek(to position: TimeInterval) {
        service.seek(to: position)
        snapshot = service.snapshot
    }

    func enqueueNext(_ track: TrackSummary) {
        service.enqueueNext(track)
        snapshot = service.snapshot
    }

    /// 按显示顺序批量插入下一曲，服务更新结束后一次发布队列快照。
    func enqueueNext(_ tracks: [TrackSummary]) {
        guard let first = tracks.first else { return }
        if currentTrack == nil {
            service.enqueueNext(first)
            for track in tracks.dropFirst().reversed() { service.enqueueNext(track) }
        } else {
            for track in tracks.reversed() { service.enqueueNext(track) }
        }
        snapshot = service.snapshot
    }

    func moveQueueTracks(from offsets: IndexSet, to destination: Int) {
        service.moveQueueTracks(from: offsets, to: destination)
        snapshot = service.snapshot
    }

    func restoreQueueHistory(id: UUID) {
        service.restoreQueueHistory(id: id)
        snapshot = service.snapshot
    }

    func togglePlayMode() {
        service.togglePlayMode()
        snapshot = service.snapshot
    }

    func toggleFavoriteCurrent() {
        guard let track = currentTrack else { return }
        toggleFavorite(track)
    }

    func toggleFavorite(_ track: TrackSummary) {
        service.toggleFavorite(track.id)
        snapshot = service.snapshot
    }

    func favoriteAll(_ tracks: [TrackSummary]) {
        var seen = snapshot.favoriteTrackIDs
        for track in tracks where seen.insert(track.id).inserted {
            service.toggleFavorite(track.id)
        }
        snapshot = service.snapshot
    }

    func selectQuality(_ option: AudioQualityOption) {
        service.selectQuality(option)
        snapshot = service.snapshot
    }

    func updateTuning(_ tuning: PlaybackTuning) {
        service.updateTuning(tuning)
        snapshot = service.snapshot
    }

    func setSleepTimer(_ minutes: Int?) {
        service.setSleepTimer(minutes)
        snapshot = service.snapshot
    }

    func setVolume(_ volume: Double) {
        service.setVolume(volume)
        snapshot = service.snapshot
    }

    func updateFlowBackgroundConfig(_ config: FlowBackgroundConfig) {
        service.updateFlowBackgroundConfig(config)
        snapshot = service.snapshot
    }

    static func mock(tracks: [TrackSummary] = MockMusicCatalogData.tracks, startsPlaying: Bool = true, persistsQueueHistory: Bool = false) -> PlaybackStore {
        let repository = persistsQueueHistory ? MockQueueHistoryRepository(defaults: .standard) : nil
        return PlaybackStore(service: MockPlaybackService(tracks: tracks, startsPlaying: startsPlaying, historyRepository: repository))
    }
}

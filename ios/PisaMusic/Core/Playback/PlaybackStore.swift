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
    var queue: [TrackSummary] { snapshot.queue }
    var isPlaying: Bool { snapshot.isPlaying }
    var canTogglePlayback: Bool { currentTrack != nil }
    var canPlayNext: Bool { queue.count > 1 }

    func position(at date: Date = Date()) -> TimeInterval {
        snapshot.position(at: date)
    }

    func play(_ track: TrackSummary, queue: [TrackSummary]) {
        service.play(track, queue: queue)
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

    static func mock(tracks: [TrackSummary] = MockMusicCatalogData.tracks, startsPlaying: Bool = true) -> PlaybackStore {
        PlaybackStore(service: MockPlaybackService(tracks: tracks, startsPlaying: startsPlaying))
    }
}

import Foundation

struct PlaybackSnapshot {
    var queue: [TrackSummary] = []
    var queueID = UUID()
    var queueTitle = "临时播放队列"
    var queueCreatedAt = Date()
    var queueHistory: [PlaybackQueueHistoryEntry] = []
    var index: Int? = nil
    var isPlaying = false
    var elapsed: TimeInterval = 0
    var updatedAt = Date()
    var playMode: PlayMode = .order
    var favoriteTrackIDs: Set<String> = ["mock-03", "mock-04", "mock-06"]
    var selectedQuality: AudioQualityOption = .lossless
    var tuning = PlaybackTuning()
    var sleepTimerMinutes: Int? = nil
    var volume: Double = 0.68
    var flowBackgroundConfig = FlowBackgroundConfig()
    var lastSwitchDirection: TrackSwitchDirection = .next
    var switchRevision: Int = 0

    var currentTrack: TrackSummary? {
        guard let index, queue.indices.contains(index) else { return nil }
        return queue[index]
    }

    func position(at date: Date = Date()) -> TimeInterval {
        let delta = isPlaying ? max(0, date.timeIntervalSince(updatedAt)) * tuning.speed : 0
        return min(currentTrack?.duration ?? 0, elapsed + delta)
    }
}

/// 播放状态和命令协议。当前实现模拟进度与队列，后续替换为原生音频服务。
protocol PlaybackService {
    var snapshot: PlaybackSnapshot { get }
    mutating func play(_ track: TrackSummary, queue: [TrackSummary], queueTitle: String?)
    mutating func selectTrack(at index: Int)
    mutating func togglePlayback()
    mutating func skip(by offset: Int)
    mutating func seek(to position: TimeInterval)
    mutating func enqueueNext(_ track: TrackSummary)
    mutating func moveQueueTracks(from offsets: IndexSet, to destination: Int)
    mutating func restoreQueueHistory(id: UUID)
    mutating func togglePlayMode()
    mutating func toggleFavorite(_ trackID: String)
    mutating func selectQuality(_ option: AudioQualityOption)
    mutating func updateTuning(_ tuning: PlaybackTuning)
    mutating func setSleepTimer(_ minutes: Int?)
    mutating func setVolume(_ volume: Double)
    mutating func updateFlowBackgroundConfig(_ config: FlowBackgroundConfig)
}

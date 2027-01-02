import Foundation

struct PlaybackSnapshot: Equatable {
    var queue: [TrackSummary] = []
    var queueID = UUID()
    var queueTitle = "临时播放队列"
    var queueCreatedAt = Date()
    var queueHistory: [PlaybackQueueHistoryEntry] = []
    var index: Int? = nil
    var isPlaying = false
    var wantsPlayback = false
    var isBuffering = false
    var failure: PlaybackFailure?
    var effectiveQualityKey: String?
    var effectiveQualityLabel: String?
    var requestedQualityKey: String?
    var isSwitchingQuality = false
    var elapsed: TimeInterval = 0
    var updatedAt = Date()
    var playbackSessionID: UUID?
    var clockSampleUptime: TimeInterval?
    var clockRevision = 0
    var lyricState: PlaybackLyricState = .idle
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

    /// 时钟和音量独立更新，页面按需观察。
    func presentationEquals(_ other: Self) -> Bool {
        var lhs = self, rhs = other
        lhs.elapsed = 0; rhs.elapsed = 0
        lhs.updatedAt = .distantPast; rhs.updatedAt = .distantPast
        lhs.clockSampleUptime = nil; rhs.clockSampleUptime = nil
        lhs.volume = 0; rhs.volume = 0
        return lhs == rhs
    }

    func position(at date: Date = Date()) -> TimeInterval {
        let sampleDelta = clockSampleUptime.map { min(0.32, max(0, ProcessInfo.processInfo.systemUptime - $0)) }
            ?? max(0, date.timeIntervalSince(updatedAt))
        let position = max(0, elapsed + (isPlaying ? sampleDelta * tuning.speed : 0))
        let duration = currentTrack?.duration ?? 0
        return duration > 0 ? min(duration, position) : position
    }
}

struct PlaybackFailure: Equatable {
    enum Kind: Equatable {
        case general
        case guestPlaybackQuotaExceeded
        case guestPlaybackQuotaBusy
    }

    let id = UUID()
    let message: String
    var kind: Kind = .general
}

/// 播放状态和命令协议，原生引擎主动发布状态，预览使用同步模拟队列。
protocol PlaybackService {
    var snapshot: PlaybackSnapshot { get }
    mutating func observe(_ observer: ((PlaybackSnapshot) -> Void)?)
    mutating func configureIdentity(_ provider: @escaping () -> PlaybackIdentity)
    var isNative: Bool { get }
    mutating func play(_ track: TrackSummary, queue: [TrackSummary], queueTitle: String?)
    mutating func selectTrack(at index: Int)
    mutating func retryLyrics()
    mutating func togglePlayback()
    mutating func skip(by offset: Int)
    mutating func seek(to position: TimeInterval)
    mutating func appendToQueue(_ tracks: [TrackSummary]) -> TrackAddResult
    @discardableResult mutating func enqueueNext(_ tracks: [TrackSummary]) -> Bool
    mutating func moveQueueTracks(from offsets: IndexSet, to destination: Int)
    mutating func restoreQueueHistory(id: UUID)
    mutating func togglePlayMode()
    mutating func toggleFavorite(_ trackID: String)
    mutating func selectQuality(_ option: AudioQualityOption)
    mutating func selectQuality(key: String)
    mutating func updateTuning(_ tuning: PlaybackTuning)
    mutating func setSleepTimer(_ minutes: Int?)
    mutating func setVolume(_ volume: Double)
    mutating func updateFlowBackgroundConfig(_ config: FlowBackgroundConfig)
}


extension PlaybackService {
    mutating func observe(_ observer: ((PlaybackSnapshot) -> Void)?) {}
    mutating func configureIdentity(_ provider: @escaping () -> PlaybackIdentity) {}
    var isNative: Bool { false }
    @discardableResult
    mutating func enqueueNext(_ track: TrackSummary) -> Bool { enqueueNext([track]) }
    mutating func retryLyrics() {}
    mutating func selectQuality(key: String) {}
}

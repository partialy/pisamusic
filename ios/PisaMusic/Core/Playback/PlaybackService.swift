import Foundation

struct PlaybackSnapshot {
    var queue: [TrackSummary] = []
    var index: Int? = nil
    var isPlaying = false
    var elapsed: TimeInterval = 0
    var updatedAt = Date()

    var currentTrack: TrackSummary? {
        guard let index, queue.indices.contains(index) else { return nil }
        return queue[index]
    }

    func position(at date: Date = Date()) -> TimeInterval {
        let offset = isPlaying ? max(0, date.timeIntervalSince(updatedAt)) : 0
        return min(currentTrack?.duration ?? 0, elapsed + offset)
    }
}

/// 播放状态和命令协议。当前实现模拟进度与队列，后续替换为原生音频服务。
protocol PlaybackService {
    var snapshot: PlaybackSnapshot { get }
    mutating func play(_ track: TrackSummary, queue: [TrackSummary])
    mutating func togglePlayback()
    mutating func skip(by offset: Int)
    mutating func seek(to position: TimeInterval)
    mutating func enqueueNext(_ track: TrackSummary)
}

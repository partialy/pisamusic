import Foundation

struct PlaybackQueueState: PlaybackService {
    private(set) var snapshot = PlaybackSnapshot()
    private let historyRepository: PlaybackQueueHistoryRepository?
    private let persistsActiveQueue: Bool

    init(tracks: [TrackSummary] = [], startsPlaying: Bool = true, historyRepository: PlaybackQueueHistoryRepository? = nil, includeExamples: Bool = true) {
        self.historyRepository = historyRepository
        persistsActiveQueue = !includeExamples && historyRepository != nil
        snapshot.queue = tracks
        snapshot.index = tracks.isEmpty ? nil : 0
        snapshot.isPlaying = startsPlaying && !tracks.isEmpty
        snapshot.elapsed = tracks.first.map { min(42, $0.duration) } ?? 0
        snapshot.queueTitle = "今日歌曲推荐"
        snapshot.queueHistory = historyRepository?.load() ?? (includeExamples ? PlaybackQueueHistoryRepository.examples(from: tracks) : [])
        snapshot.wantsPlayback = snapshot.isPlaying
        if !includeExamples {
            snapshot.favoriteTrackIDs.removeAll()
            if let entry = historyRepository?.loadCurrent() {
                snapshot.queueID = entry.id
                snapshot.queueTitle = entry.title
                snapshot.queueCreatedAt = entry.createdAt
                snapshot.queue = entry.tracks
                snapshot.index = entry.currentIndex
                let limit = entry.currentTrack.duration
                snapshot.elapsed = limit > 0 ? min(limit, entry.position) : entry.position
                snapshot.playMode = entry.playMode
                snapshot.isPlaying = false
                snapshot.wantsPlayback = false
            }
        }
    }

    mutating func play(_ track: TrackSummary, queue: [TrackSummary], queueTitle: String?) {
        let previousIndex = snapshot.index
        let replacement = queue.contains(where: { $0.id == track.id }) ? queue : [track] + queue
        if replacement.map(\.id) != snapshot.queue.map(\.id) {
            archiveCurrentQueue(persist: !persistsActiveQueue)
            snapshot.queueID = UUID()
            snapshot.queueCreatedAt = Date()
            snapshot.queueTitle = queueTitle ?? "临时播放队列"
        } else if let queueTitle {
            snapshot.queueTitle = queueTitle
        }
        snapshot.queue = replacement
        let nextIndex = snapshot.queue.firstIndex { $0.id == track.id }
        snapshot.index = nextIndex
        snapshot.elapsed = 0
        snapshot.updatedAt = Date()
        snapshot.isPlaying = true
        snapshot.wantsPlayback = true
        if let previousIndex, let nextIndex {
            snapshot.lastSwitchDirection = nextIndex < previousIndex ? .previous : .next
        } else {
            snapshot.lastSwitchDirection = .direct
        }
        snapshot.switchRevision += 1
    }

    mutating func selectTrack(at index: Int) {
        guard snapshot.queue.indices.contains(index) else { return }
        if snapshot.index == index { return }
        let previous = snapshot.index ?? index
        snapshot.index = index
        snapshot.elapsed = 0
        snapshot.updatedAt = Date()
        snapshot.isPlaying = true
        snapshot.wantsPlayback = true
        snapshot.lastSwitchDirection = index < previous ? .previous : .next
        snapshot.switchRevision += 1
    }

    mutating func togglePlayback() {
        guard let track = snapshot.currentTrack else { return }
        let now = Date()
        let position = snapshot.position(at: now)
        snapshot.elapsed = position >= track.duration && !snapshot.isPlaying ? 0 : position
        snapshot.updatedAt = now
        snapshot.isPlaying.toggle()
        snapshot.wantsPlayback = snapshot.isPlaying
    }

    mutating func skip(by offset: Int) {
        guard let index = snapshot.index, !snapshot.queue.isEmpty else { return }
        let count = snapshot.queue.count
        if snapshot.playMode == .shuffle && count > 1 && offset != 0 {
            var next = Int.random(in: 0..<count)
            if next == index { next = (index + 1) % count }
            snapshot.index = next
        } else {
            snapshot.index = (index + offset % count + count) % count
        }
        snapshot.elapsed = 0
        snapshot.updatedAt = Date()
        snapshot.isPlaying = true
        snapshot.wantsPlayback = true
        snapshot.lastSwitchDirection = offset < 0 ? .previous : .next
        snapshot.switchRevision += 1
    }

    mutating func seek(to position: TimeInterval) {
        guard let track = snapshot.currentTrack else { return }
        snapshot.elapsed = max(0, min(track.duration, position))
        snapshot.updatedAt = Date()
    }

    /// 歌单添加面板的「播放队列」目标始终追加队尾，保持当前曲目和播放状态。
    mutating func appendToQueue(_ tracks: [TrackSummary]) -> TrackAddResult {
        var result = TrackAddResult()
        var keys = Set(snapshot.queue.map(\.collectionKey))
        let added = tracks.filter { track in
            guard track.playable != false else { result.unavailable += 1; return false }
            guard keys.insert(track.collectionKey).inserted else { result.existing += 1; return false }
            return true
        }
        guard let first = added.first else { return result }
        result.added = added.count
        if snapshot.currentTrack == nil {
            play(first, queue: added, queueTitle: nil)
            snapshot.isPlaying = false
            snapshot.wantsPlayback = false
        } else {
            snapshot.queue.append(contentsOf: added)
        }
        return result
    }

    @discardableResult
    mutating func enqueueNext(_ tracks: [TrackSummary]) -> Bool {
        let currentID = snapshot.currentTrack?.id
        var seen = Set<String>()
        let candidates = tracks.filter { $0.playable != false && $0.id != currentID && seen.insert($0.id).inserted }
        guard let first = candidates.first else { return false }

        guard let index = snapshot.index, snapshot.queue.indices.contains(index) else {
            play(first, queue: candidates, queueTitle: nil)
            snapshot.isPlaying = false
            snapshot.wantsPlayback = false
            return true
        }
        let candidateIDs = Set(candidates.map(\.id))
        let removedBefore = snapshot.queue[..<index].reduce(0) { $0 + (candidateIDs.contains($1.id) ? 1 : 0) }
        var queue = snapshot.queue.filter { !candidateIDs.contains($0.id) }
        let currentIndex = index - removedBefore
        queue.insert(contentsOf: candidates, at: currentIndex + 1)
        guard queue != snapshot.queue else { return false }
        snapshot.queue = queue
        snapshot.index = currentIndex
        return true
    }

    mutating func moveQueueTracks(from offsets: IndexSet, to destination: Int) {
        let valid = offsets.filter { snapshot.queue.indices.contains($0) }
        guard !valid.isEmpty, (0...snapshot.queue.count).contains(destination) else { return }
        let moved = Set(valid)
        var positions = snapshot.queue.indices.filter { !moved.contains($0) }
        let insertion = destination - valid.filter { $0 < destination }.count
        positions.insert(contentsOf: valid, at: insertion)
        let current = snapshot.index.flatMap { positions.firstIndex(of: $0) }
        snapshot.queue = positions.map { snapshot.queue[$0] }
        snapshot.index = current
    }

    mutating func restoreQueueHistory(id: UUID) {
        guard let entry = snapshot.queueHistory.first(where: { $0.id == id }),
              entry.tracks.indices.contains(entry.currentIndex) else { return }
        archiveCurrentQueue(persist: false)
        snapshot.queueHistory.removeAll { $0.id == id }
        snapshot.queueID = entry.id
        snapshot.queueTitle = entry.title
        snapshot.queueCreatedAt = entry.createdAt
        snapshot.queue = entry.tracks
        snapshot.index = entry.currentIndex
        snapshot.elapsed = min(entry.currentTrack.duration, max(0, entry.position))
        snapshot.updatedAt = Date()
        snapshot.playMode = entry.playMode
        snapshot.isPlaying = true
        snapshot.wantsPlayback = true
        snapshot.lastSwitchDirection = .direct
        snapshot.switchRevision += 1
        if !persistsActiveQueue { historyRepository?.save(snapshot.queueHistory) }
    }

    mutating func archiveCurrentQueue(persist: Bool = true) {
        guard let index = snapshot.index, snapshot.queue.indices.contains(index) else { return }
        let now = Date()
        let entry = PlaybackQueueHistoryEntry(
            id: snapshot.queueID, title: snapshot.queueTitle, tracks: snapshot.queue,
            currentIndex: index, position: snapshot.position(at: now), playMode: snapshot.playMode,
            createdAt: snapshot.queueCreatedAt, updatedAt: now
        )
        snapshot.queueHistory.removeAll { $0.id == entry.id }
        snapshot.queueHistory.insert(entry, at: 0)
        snapshot.queueHistory = Array(snapshot.queueHistory.prefix(30))
        if persist { historyRepository?.save(snapshot.queueHistory) }
    }

    func persistCurrent(replaceTracks: Bool, includeHistory: Bool = false) {
        guard persistsActiveQueue, let index = snapshot.index, snapshot.queue.indices.contains(index) else { return }
        let now = Date()
        let entry = PlaybackQueueHistoryEntry(id: snapshot.queueID, title: snapshot.queueTitle, tracks: snapshot.queue,
            currentIndex: index, position: snapshot.position(at: now), playMode: snapshot.playMode,
            createdAt: snapshot.queueCreatedAt, updatedAt: now)
        historyRepository?.saveCurrent(entry, replaceTracks: replaceTracks, history: includeHistory ? snapshot.queueHistory : nil)
    }

    mutating func synchronize(position: TimeInterval, duration: TimeInterval? = nil, playing: Bool, requested: Bool, buffering: Bool, failure: PlaybackFailure? = nil, qualityKey: String? = nil) {
        if let duration, duration.isFinite, duration > 0, let index = snapshot.index, snapshot.queue.indices.contains(index) {
            if abs(snapshot.queue[index].duration - duration) > 0.01 { snapshot.queue[index].duration = duration }
        }
        let limit = snapshot.currentTrack?.duration ?? 0
        snapshot.elapsed = position.isFinite ? max(0, limit > 0 ? min(limit, position) : position) : 0
        snapshot.updatedAt = .now
        snapshot.isPlaying = playing
        snapshot.wantsPlayback = requested
        snapshot.isBuffering = buffering
        snapshot.failure = failure
        snapshot.effectiveQualityKey = qualityKey
    }

    mutating func setPlayMode(_ mode: PlayMode) { snapshot.playMode = mode }

    mutating func togglePlayMode() {
        snapshot.playMode = snapshot.playMode.next()
    }

    mutating func toggleFavorite(_ trackID: String) {
        if snapshot.favoriteTrackIDs.contains(trackID) {
            snapshot.favoriteTrackIDs.remove(trackID)
        } else {
            snapshot.favoriteTrackIDs.insert(trackID)
        }
    }

    mutating func selectQuality(_ option: AudioQualityOption) {
        snapshot.selectedQuality = option
    }

    mutating func updateTuning(_ tuning: PlaybackTuning) {
        let now = Date()
        snapshot.elapsed = snapshot.position(at: now)
        snapshot.updatedAt = now
        snapshot.tuning = PlaybackTuning(
            speed: min(2.0, max(0.5, tuning.speed)),
            pitchSemitones: min(6, max(-6, tuning.pitchSemitones))
        )
    }

    mutating func setSleepTimer(_ minutes: Int?) {
        snapshot.sleepTimerMinutes = minutes
    }

    mutating func setVolume(_ volume: Double) {
        snapshot.volume = min(1.0, max(0.0, volume))
    }

    mutating func updateFlowBackgroundConfig(_ config: FlowBackgroundConfig) {
        snapshot.flowBackgroundConfig = FlowBackgroundConfig(
            glowIntensity: min(1.0, max(0.0, config.glowIntensity)),
            motionAmplitude: min(1.0, max(0.0, config.motionAmplitude)),
            speedMultiplier: min(2.0, max(0.2, config.speedMultiplier))
        )
    }
}

// 静态预览继续沿用同一队列状态机。
typealias MockPlaybackService = PlaybackQueueState

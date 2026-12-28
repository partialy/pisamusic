import Foundation

struct MockPlaybackService: PlaybackService {
    private(set) var snapshot = PlaybackSnapshot()

    init(tracks: [TrackSummary] = [], startsPlaying: Bool = true) {
        snapshot.queue = tracks
        snapshot.index = tracks.isEmpty ? nil : 0
        snapshot.isPlaying = startsPlaying && !tracks.isEmpty
        snapshot.elapsed = tracks.first.map { min(42, $0.duration) } ?? 0
    }

    mutating func play(_ track: TrackSummary, queue: [TrackSummary]) {
        let previousIndex = snapshot.index
        snapshot.queue = queue.contains(where: { $0.id == track.id }) ? queue : [track] + queue
        let nextIndex = snapshot.queue.firstIndex { $0.id == track.id }
        snapshot.index = nextIndex
        snapshot.elapsed = 0
        snapshot.updatedAt = Date()
        snapshot.isPlaying = true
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
        snapshot.lastSwitchDirection = offset < 0 ? .previous : .next
        snapshot.switchRevision += 1
    }

    mutating func seek(to position: TimeInterval) {
        guard let track = snapshot.currentTrack else { return }
        snapshot.elapsed = max(0, min(track.duration, position))
        snapshot.updatedAt = Date()
    }

    mutating func enqueueNext(_ track: TrackSummary) {
        guard let index = snapshot.index, snapshot.currentTrack != nil else {
            play(track, queue: [track])
            snapshot.isPlaying = false
            return
        }
        if track.id == snapshot.currentTrack?.id { return }
        var queue = snapshot.queue
        let currentID = snapshot.currentTrack?.id
        queue.removeAll { $0.id == track.id }
        let currentIndex = queue.firstIndex { $0.id == currentID } ?? min(index, queue.count - 1)
        queue.insert(track, at: currentIndex + 1)
        snapshot.queue = queue
        snapshot.index = currentIndex
    }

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

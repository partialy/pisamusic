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
        snapshot.queue = queue.contains(where: { $0.id == track.id }) ? queue : [track] + queue
        snapshot.index = snapshot.queue.firstIndex { $0.id == track.id }
        snapshot.elapsed = 0
        snapshot.updatedAt = Date()
        snapshot.isPlaying = true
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
        snapshot.index = (index + offset % count + count) % count
        snapshot.elapsed = 0
        snapshot.updatedAt = Date()
        snapshot.isPlaying = true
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
}

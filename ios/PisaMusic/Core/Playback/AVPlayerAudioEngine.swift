import Foundation
import AVFoundation

/// 只管理实际媒体项、音频时钟与 AVPlayer 状态，不负责歌曲身份、队列或网络取链。
@MainActor
final class AVPlayerAudioEngine {
    struct State {
        let position: TimeInterval
        let duration: TimeInterval?
        let playing: Bool
        let waiting: Bool
        let ready: Bool
    }
    enum Event { case ready, changed, clockSample, ended, failed }

    private let player = AVPlayer()
    private var cacheLoader: AudioCacheLoader?
    var usesCacheLoader: Bool { cacheLoader != nil }
    private let session: PlaybackAudioSession
    private var startRevision = 0
    private var desiredSpeed = 1.0
    private var releaseTask: Task<Void, Never>?
    private var statusObservation: NSKeyValueObservation?
    private var controlObservation: NSKeyValueObservation?
    private var endObserver: NSObjectProtocol?
    private var failedObserver: NSObjectProtocol?
    private var timeObserver: Any?
    var onEvent: ((Event) -> Void)?

    init(session: PlaybackAudioSession? = nil) {
        self.session = session ?? .init()
        player.actionAtItemEnd = .pause
        player.automaticallyWaitsToMinimizeStalling = true
        controlObservation = player.observe(\.timeControlStatus, options: [.new]) { [weak self] _, _ in
            Task { @MainActor in self?.onEvent?(.changed) }
        }
        timeObserver = player.addPeriodicTimeObserver(forInterval: CMTime(seconds: 0.20, preferredTimescale: 600), queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.onEvent?(.clockSample) }
        }
    }

    var state: State {
        let duration = player.currentItem?.duration.seconds
        let position = player.currentTime().seconds
        return .init(position: position.isFinite ? max(0, position) : 0,
                     duration: duration.flatMap { $0.isFinite && $0 > 0 ? $0 : nil },
                     playing: player.timeControlStatus == .playing,
                     waiting: player.timeControlStatus == .waitingToPlayAtSpecifiedRate,
                     ready: player.currentItem?.status == .readyToPlay)
    }

    func load(_ url: URL, cache: AudioCacheDescriptor? = nil) {
        stop()
        let item: AVPlayerItem
        if let cache {
            let loader = AudioCacheLoader(url: url, descriptor: cache)
            cacheLoader = loader
            item = AVPlayerItem(asset: loader.asset())
        } else {
            item = AVPlayerItem(url: url)
        }
        item.audioTimePitchAlgorithm = .timeDomain
        player.replaceCurrentItem(with: item)
        statusObservation = item.observe(\.status, options: [.initial, .new]) { [weak self, weak item] _, _ in
            Task { @MainActor in
                guard let self, let item, self.player.currentItem === item else { return }
                switch item.status {
                case .readyToPlay: self.onEvent?(.ready)
                case .failed: self.onEvent?(.failed)
                default: self.onEvent?(.changed)
                }
            }
        }
        endObserver = NotificationCenter.default.addObserver(forName: .AVPlayerItemDidPlayToEndTime, object: item, queue: .main) { [weak self, weak item] _ in
            Task { @MainActor in
                guard let self, let item, self.player.currentItem === item else { return }
                self.onEvent?(.ended)
            }
        }
        failedObserver = NotificationCenter.default.addObserver(forName: .AVPlayerItemFailedToPlayToEndTime, object: item, queue: .main) { [weak self, weak item] _ in
            Task { @MainActor in
                guard let self, let item, self.player.currentItem === item else { return }
                self.onEvent?(.failed)
            }
        }
    }

    func play(speed: Double, completion: @escaping (Result<Void, Error>) -> Void) {
        releaseTask?.cancel()
        releaseTask = nil
        startRevision += 1
        let revision = startRevision
        desiredSpeed = speed
        session.activate { [weak self] result in
            guard let self, self.startRevision == revision else { return }
            if case .success = result { self.player.rate = Float(self.desiredSpeed) }
            completion(result)
        }
    }

    func cancelPendingStart() { startRevision += 1 }

    func pause() {
        cancelPendingStart()
        player.pause()
    }

    /// 短时间连续播停时合并系统 Session 切换，普通暂停立即停止 AVPlayer。
    func deactivateSession(after delay: Duration? = nil) {
        releaseTask?.cancel()
        guard let delay else {
            releaseTask = nil
            session.deactivate()
            return
        }
        releaseTask = Task { [weak self] in
            do { try await Task.sleep(for: delay) } catch { return }
            guard let self, !Task.isCancelled else { return }
            self.releaseTask = nil
            self.session.deactivate()
        }
    }

    func updateSpeed(_ speed: Double) {
        desiredSpeed = speed
        if player.rate > 0 { player.rate = Float(speed) }
    }
    func setVolume(_ volume: Double) { player.volume = Float(volume) }

    func seek(to position: TimeInterval, completion: @escaping (Bool) -> Void) {
        guard let item = player.currentItem else { completion(false); return }
        let seconds = max(0, position)
        player.seek(to: CMTime(seconds: seconds, preferredTimescale: 600), toleranceBefore: .zero, toleranceAfter: .zero) { [weak self, weak item] done in
            Task { @MainActor in
                guard let self, let item, self.player.currentItem === item else { completion(false); return }
                completion(done)
            }
        }
    }

    func stop() {
        pause()
        player.currentItem?.cancelPendingSeeks()
        statusObservation?.invalidate(); statusObservation = nil
        if let endObserver { NotificationCenter.default.removeObserver(endObserver) }; endObserver = nil
        if let failedObserver { NotificationCenter.default.removeObserver(failedObserver) }; failedObserver = nil
        player.replaceCurrentItem(with: nil)
        cacheLoader?.stop()
        cacheLoader = nil
    }
}

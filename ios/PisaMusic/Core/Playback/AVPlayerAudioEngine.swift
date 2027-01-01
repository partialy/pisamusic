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
    enum Event { case ready, changed, ended, failed }

    private let player = AVPlayer()
    private var statusObservation: NSKeyValueObservation?
    private var controlObservation: NSKeyValueObservation?
    private var endObserver: NSObjectProtocol?
    private var failedObserver: NSObjectProtocol?
    private var timeObserver: Any?
    var onEvent: ((Event) -> Void)?

    init() {
        player.actionAtItemEnd = .pause
        player.automaticallyWaitsToMinimizeStalling = true
        controlObservation = player.observe(\.timeControlStatus, options: [.new]) { [weak self] _, _ in
            Task { @MainActor in self?.onEvent?(.changed) }
        }
        timeObserver = player.addPeriodicTimeObserver(forInterval: CMTime(seconds: 0.20, preferredTimescale: 600), queue: .main) { [weak self] _ in
            Task { @MainActor in self?.onEvent?(.changed) }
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

    func load(_ url: URL) {
        stop()
        let item = AVPlayerItem(url: url)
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

    func play(speed: Double) throws {
        #if canImport(UIKit)
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.playback, mode: .default)
        try session.setActive(true)
        #endif
        player.rate = Float(speed)
    }
    func pause() { player.pause() }
    func deactivateSession() {
        #if canImport(UIKit)
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        #endif
    }
    func updateSpeed(_ speed: Double) { if player.rate > 0 { player.rate = Float(speed) } }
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
        player.pause()
        player.currentItem?.cancelPendingSeeks()
        statusObservation?.invalidate(); statusObservation = nil
        if let endObserver { NotificationCenter.default.removeObserver(endObserver) }; endObserver = nil
        if let failedObserver { NotificationCenter.default.removeObserver(failedObserver) }; failedObserver = nil
        player.replaceCurrentItem(with: nil)
    }
}

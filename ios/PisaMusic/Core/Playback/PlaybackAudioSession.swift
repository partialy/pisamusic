import Foundation
import AVFoundation

/// 系统音频会话的状态仅在串行队列访问，激活结果返回主线程。
nonisolated final class PlaybackAudioSession: @unchecked Sendable {
    private let queue = DispatchQueue(label: "cn.partialy.pisa.audio-session", qos: .userInitiated)
    private let activateOperation: @Sendable () throws -> Void
    private let deactivateOperation: @Sendable () -> Void
    // 只在 queue 内访问。冷启动尚未启用系统会话，无需释放。
    private var ownsSession = false

    init(
        activate: @escaping @Sendable () throws -> Void = {
            #if canImport(UIKit)
            let session = AVAudioSession.sharedInstance()
            if session.category != .playback || session.mode != .default {
                try session.setCategory(.playback, mode: .default)
            }
            try session.setActive(true)
            #endif
        },
        deactivate: @escaping @Sendable () -> Void = {
            #if canImport(UIKit)
            try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
            #endif
        }
    ) {
        activateOperation = activate
        deactivateOperation = deactivate
    }

    func activate(completion: @escaping @MainActor (Result<Void, Error>) -> Void) {
        queue.async { [self] in
            let result = Result {
                try activateOperation()
                ownsSession = true
            }
            DispatchQueue.main.async { completion(result) }
        }
    }

    func deactivate() {
        queue.async { [self] in
            guard ownsSession else { return }
            deactivateOperation()
            ownsSession = false
        }
    }
}

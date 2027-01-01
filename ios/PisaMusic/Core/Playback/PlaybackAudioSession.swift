import Foundation
import AVFoundation

/// 系统音频会话可能等待底层音频设备完成状态切换，统一在串行队列执行。
@MainActor
final class PlaybackAudioSession {
    private let queue = DispatchQueue(label: "cn.partialy.pisa.audio-session", qos: .userInitiated)
    private let activateOperation: @Sendable () throws -> Void
    private let deactivateOperation: @Sendable () -> Void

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
        let operation = activateOperation
        queue.async {
            let result = Result { try operation() }
            DispatchQueue.main.async { completion(result) }
        }
    }

    func deactivate() {
        queue.async(execute: deactivateOperation)
    }
}

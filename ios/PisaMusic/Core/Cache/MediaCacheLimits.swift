import Foundation

nonisolated struct MediaCacheLimits: Equatable, Sendable {
    static let megabyte: Int64 = 1024 * 1024
    static let imageChoices = [500, 1024, 2048]
    static let audioChoices = [1024, 2048, 4096, 8192]
    static let maximumAudioMB = Int(Int64.max / megabyte) - 4096

    let imageMB: Int
    let audioMB: Int

    init(imageMB: Int = 500, audioMB: Int = 1024) {
        self.imageMB = Self.imageChoices.contains(imageMB) ? imageMB : 500
        self.audioMB = min(Self.maximumAudioMB, max(1024, audioMB))
    }

    func capacity(_ kind: MediaCacheKind) -> Int64 {
        switch kind {
        case .audio: Int64(audioMB) * Self.megabyte
        case .images: Int64(imageMB) * Self.megabyte
        case .lyrics: 32 * Self.megabyte
        }
    }

    var total: Int64 { MediaCacheKind.allCases.reduce(0) { $0 + capacity($1) } }
}

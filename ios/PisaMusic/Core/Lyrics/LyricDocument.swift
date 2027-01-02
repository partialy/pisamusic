import Foundation

nonisolated enum LyricFormat: String, Codable, Sendable {
    case lrc, krc, yrc, qrc, plain
}

/// 曲目歌词的统一时间轴。所有时间为媒体时间（秒）。
nonisolated struct LyricDocument: Sendable, Equatable, Codable {
    let format: LyricFormat
    let lines: [LyricLine]
    var hasWordTiming: Bool { lines.contains { $0.words?.isEmpty == false } }
}

nonisolated enum PlaybackLyricState: Equatable, Sendable {
    case idle, loading, unavailable, failed
    case available(LyricDocument)

    var document: LyricDocument? {
        if case .available(let document) = self { return document }
        return nil
    }
}

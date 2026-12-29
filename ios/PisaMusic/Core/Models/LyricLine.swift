import Foundation

struct LyricWordTiming: Hashable, Codable, Sendable {
    let text: String
    let start: TimeInterval
    let duration: TimeInterval
}

/// 单行时间戳歌词（支持原文、中文译文与音译副行）。
struct LyricLine: Identifiable, Hashable, Codable {
    let id: String
    let time: TimeInterval
    let text: String
    var translation: String? = nil
    var romanization: String? = nil
    var words: [LyricWordTiming]? = nil
}

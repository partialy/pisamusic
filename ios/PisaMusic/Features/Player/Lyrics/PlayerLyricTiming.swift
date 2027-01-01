import Foundation

struct PlayerLyricInterlude: Equatable {
    let start: TimeInterval
    let end: TimeInterval
    let nextLineIndex: Int
}

enum PlayerLyricTiming {
    static func activeIndex(in lyrics: [LyricLine], at time: TimeInterval) -> Int? {
        var lower = 0
        var upper = lyrics.count
        while lower < upper {
            let middle = lower + (upper - lower) / 2
            if lyrics[middle].time <= time {
                lower = middle + 1
            } else {
                upper = middle
            }
        }
        return lower > 0 ? lower - 1 : nil
    }

    static func interludes(in lyrics: [LyricLine]) -> [PlayerLyricInterlude] {
        var sungUntil: TimeInterval? = 0
        var gaps: [PlayerLyricInterlude] = []
        for (index, line) in lyrics.enumerated() where !line.text.isEmpty {
            if let sungUntil, line.time - sungUntil > 5 {
                gaps.append(PlayerLyricInterlude(start: sungUntil, end: line.time, nextLineIndex: index))
            }
            if let end = line.endTime ?? line.words?.filter({ !$0.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty })
                .map({ $0.start + $0.duration }).filter(\.isFinite).max(), end > line.time {
                sungUntil = max(sungUntil ?? line.time, end)
            } else {
                sungUntil = nil
            }
        }
        return gaps
    }
}

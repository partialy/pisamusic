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

    static func segments(for line: LyricLine, until end: TimeInterval, animatesUntimedLine: Bool, revealDuration: TimeInterval = 2.2) -> [LyricWordTiming] {
        if let words = line.words, !words.isEmpty, words.map(\.text).joined() == line.text,
           words.allSatisfy({ $0.start.isFinite && $0.duration.isFinite && $0.duration > 0 }) {
            return words
        }
        guard animatesUntimedLine, !line.text.isEmpty, end > line.time else { return [] }

        // 只有行时间戳时，特效使用短暂入场节奏，跳播始终使用原行时间。
        let duration = min(revealDuration, end - line.time) / Double(line.text.count)
        return line.text.enumerated().map { index, character in
            LyricWordTiming(text: String(character), start: line.time + Double(index) * duration, duration: duration)
        }
    }

    nonisolated static func progress(at time: TimeInterval, start: TimeInterval, duration: TimeInterval) -> Double {
        min(1, max(0, (time - start) / duration))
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

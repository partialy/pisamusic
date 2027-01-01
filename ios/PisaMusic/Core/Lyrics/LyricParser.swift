import Foundation

/// 统一解析 KG、WY、QQ 与本地文本，保留原始时间轴及副歌词。
nonisolated enum LyricParser {
    private static let limit = 2 * 1024 * 1024
    private static let header = try! NSRegularExpression(pattern: #"^\[(\d+),(\d+)\]"#)
    private static let stamp = try! NSRegularExpression(pattern: #"\[(\d{1,4}):([0-5]?\d)(?:\.(\d{1,3}))?\]"#)
    private static let enhanced = try! NSRegularExpression(pattern: #"<(\d{1,4}):([0-5]?\d)(?:\.(\d{1,3}))?>"#)
    private static let krc = try! NSRegularExpression(pattern: #"<(\d+),(\d+),\d+>"#)
    private static let yrc = try! NSRegularExpression(pattern: #"\((\d+),(\d+),\d+\)"#)
    private static let qrc = try! NSRegularExpression(pattern: #"\((\d+),(\d+)\)"#)
    private static let offset = try! NSRegularExpression(pattern: #"(?im)^\[offset:([+-]?\d+)\]"#)

    static func parse(_ text: String, preferred: LyricFormat? = nil,
                      translation: String? = nil, romanization: String? = nil,
                      allowsPlainText: Bool = false) -> LyricDocument? {
        guard !Task.isCancelled, text.utf8.count <= limit else { return nil }
        let raw = unwrapXML(text.replacingOccurrences(of: "\u{FEFF}", with: ""))
        let formats = [preferred, .krc, .yrc, .qrc, .lrc].compactMap { $0 }
        var visited = Set<LyricFormat>()
        for format in formats where visited.insert(format).inserted && format != .plain {
            if Task.isCancelled { return nil }
            var lines = format == .lrc ? parseLRC(raw) : parseWord(raw, format: format)
            guard !lines.isEmpty else { continue }
            if let translation { align(&lines, secondary: secondaryLines(translation), key: \.translation) }
            if let romanization { align(&lines, secondary: secondaryLines(romanization), key: \.romanization) }
            return LyricDocument(format: format, lines: lines)
        }
        guard allowsPlainText, !raw.isEmpty else { return nil }
        let rows = raw.components(separatedBy: .newlines).map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        let lines = rows.prefix(10_000).enumerated().map { index, text in
            LyricLine(id: "plain-\(index)", time: Double(index) * 5, text: text, endTime: Double(index + 1) * 5)
        }
        return lines.isEmpty ? nil : .init(format: .plain, lines: lines)
    }

    private static func matches(_ regex: NSRegularExpression, _ text: NSString) -> [NSTextCheckingResult] {
        regex.matches(in: text as String, range: NSRange(location: 0, length: text.length))
    }

    private static func group(_ match: NSTextCheckingResult, _ index: Int, _ text: NSString) -> String {
        let range = match.range(at: index)
        return range.location == NSNotFound ? "" : text.substring(with: range)
    }

    private static func milliseconds(_ text: String) -> Double? {
        guard let value = Double(text), value.isFinite, (0...86_400_000).contains(value) else { return nil }
        return value / 1000
    }

    private static func timestamp(_ match: NSTextCheckingResult, _ text: NSString) -> Double? {
        guard let minutes = Double(group(match, 1, text)), minutes <= 1440,
              let seconds = Double(group(match, 2, text)) else { return nil }
        let fraction = Double("0." + group(match, 3, text)) ?? 0
        return minutes * 60 + seconds + fraction
    }

    private static func parseLRC(_ raw: String) -> [LyricLine] {
        let source = raw as NSString
        let adjustment = matches(offset, source).first.flatMap { Double(group($0, 1, source)) }.map { max(-86400, min(86400, $0 / 1000)) } ?? 0
        var result: [LyricLine] = []
        for row in raw.components(separatedBy: .newlines).prefix(10_000) {
            if Task.isCancelled { return [] }
            let text = row.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "\u{FEFF}", with: "") as NSString
            let tags = matches(stamp, text)
            var end = 0
            for tag in tags where tag.range.location == end {
                end = NSMaxRange(tag.range)
            }
            guard end > 0 else { continue }
            let body = text.substring(from: end) as NSString
            let inline = matches(enhanced, body)
            let plain = enhanced.stringByReplacingMatches(in: body as String, range: NSRange(location: 0, length: body.length), withTemplate: "")
            guard !plain.trimmingCharacters(in: .whitespaces).isEmpty else { continue }
            for tag in tags where NSMaxRange(tag.range) <= end {
                guard let start = timestamp(tag, text) else { continue }
                var words: [LyricWordTiming] = []
                if inline.first?.range.location == 0 {
                    for index in inline.indices {
                        let mark = inline[index]
                        let next = inline.indices.contains(index + 1) ? inline[index + 1] : nil
                        guard let begin = timestamp(mark, body) else { continue }
                        let finish = next.flatMap { timestamp($0, body) } ?? (begin + 0.5)
                        let from = NSMaxRange(mark.range)
                        let content = body.substring(with: NSRange(location: from, length: (next?.range.location ?? body.length) - from))
                        if !content.isEmpty, finish > begin {
                            words.append(.init(text: content, start: max(0, begin + adjustment), duration: finish - begin))
                        }
                    }
                }
                result.append(.init(id: "lrc-\(result.count)", time: max(0, start + adjustment), text: plain,
                                    words: words.map(\.text).joined() == plain ? words : nil))
            }
        }
        return sorted(result)
    }

    private static func parseWord(_ raw: String, format: LyricFormat) -> [LyricLine] {
        let pattern = format == .krc ? krc : format == .yrc ? yrc : qrc
        let language = format == .krc ? krcLanguage(raw) : [:]
        var result: [LyricLine] = []
        var rowIndex = 0
        for row in raw.components(separatedBy: .newlines).prefix(10_000) {
            if Task.isCancelled { return [] }
            let text = row.trimmingCharacters(in: .whitespacesAndNewlines) as NSString
            guard let tag = matches(header, text).first, let start = milliseconds(group(tag, 1, text)),
                  let duration = milliseconds(group(tag, 2, text)) else { continue }
            let index = rowIndex
            rowIndex += 1
            let body = text.substring(from: NSMaxRange(tag.range)) as NSString
            let tags = matches(pattern, body)
            guard !tags.isEmpty else { continue }
            var words: [LyricWordTiming] = []
            for i in tags.indices {
                let mark = tags[i]
                guard let value = milliseconds(group(mark, 1, body)), let length = milliseconds(group(mark, 2, body)) else { continue }
                let from = format == .qrc ? (i == 0 ? 0 : NSMaxRange(tags[i - 1].range)) : NSMaxRange(mark.range)
                let to = format == .qrc ? mark.range.location : (i + 1 < tags.count ? tags[i + 1].range.location : body.length)
                guard to >= from else { continue }
                let word = body.substring(with: NSRange(location: from, length: to - from))
                if !word.isEmpty {
                    words.append(.init(text: word, start: format == .krc ? start + value : value, duration: max(0.001, length)))
                }
            }
            let content = words.map(\.text).joined()
            guard !content.trimmingCharacters(in: .whitespaces).isEmpty else { continue }
            let trans = language[1].flatMap { $0.indices.contains(index) ? $0[index].joined() : nil }
            let roma = language[0].flatMap { $0.indices.contains(index) ? $0[index].joined(separator: " ") : nil }
            result.append(.init(id: "word-\(index)", time: start, text: content, translation: trans, romanization: roma,
                                words: words, endTime: max(start + duration, words.map { $0.start + $0.duration }.max() ?? start)))
        }
        return sorted(result)
    }

    private static func krcLanguage(_ raw: String) -> [Int: [[String]]] {
        guard let row = raw.components(separatedBy: .newlines).first(where: { $0.hasPrefix("[language:") && $0.hasSuffix("]") }),
              let data = Data(base64Encoded: String(row.dropFirst(10).dropLast())),
              let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let content = object["content"] as? [[String: Any]] else { return [:] }
        var result: [Int: [[String]]] = [:]
        for item in content {
            if let type = item["type"] as? Int, let lines = item["lyricContent"] as? [[String]] { result[type] = lines }
        }
        return result
    }

    private static func sorted(_ lines: [LyricLine]) -> [LyricLine] {
        lines.enumerated().sorted { a, b in a.element.time == b.element.time ? a.offset < b.offset : a.element.time < b.element.time }.map(\.element)
    }

    private static func secondaryLines(_ text: String) -> [LyricLine] {
        guard text.utf8.count <= limit else { return [] }
        let raw = unwrapXML(text.replacingOccurrences(of: "\u{FEFF}", with: ""))
        let lrc = parseLRC(raw)
        if !lrc.isEmpty { return lrc }
        for format: LyricFormat in [.krc, .yrc, .qrc] {
            let lines = parseWord(raw, format: format)
            if !lines.isEmpty { return lines }
        }
        return []
    }

    /// 两轮匹配：50ms 精确对齐，其次 800ms 内的近邻，副行只消费一次。
    private static func align(_ lines: inout [LyricLine], secondary: [LyricLine], key: WritableKeyPath<LyricLine, String?>) {
        var used = Set<Int>()
        var matched = Set<Int>()
        for tolerance in [0.050, 0.800] {
            var lower = 0
            for index in lines.indices where !matched.contains(index) {
                let time = lines[index].time
                while lower < secondary.count && secondary[lower].time < time - tolerance { lower += 1 }
                var candidate = lower
                var best: Int?
                var distance = tolerance + 0.000001
                while candidate < secondary.count && secondary[candidate].time <= time + tolerance {
                    let delta = abs(secondary[candidate].time - time)
                    let previous = index > 0 ? abs(secondary[candidate].time - lines[index - 1].time) : .infinity
                    let next = index + 1 < lines.count ? abs(secondary[candidate].time - lines[index + 1].time) : .infinity
                    if !used.contains(candidate), delta < distance, tolerance < 0.1 || delta <= min(previous, next) {
                        best = candidate; distance = delta
                    }
                    candidate += 1
                }
                if let best {
                    lines[index][keyPath: key] = secondary[best].text
                    used.insert(best); matched.insert(index)
                }
            }
        }
    }

    private static func unwrapXML(_ text: String) -> String {
        guard text.trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("<"),
              text.localizedCaseInsensitiveContains("LyricContent") else { return text }
        guard !text.localizedCaseInsensitiveContains("<!DOCTYPE"), !text.localizedCaseInsensitiveContains("<!ENTITY") else { return "" }
        let receiver = LyricXMLReceiver()
        // XML 属性的字面断行需要保留为字符引用。
        let pattern = try! NSRegularExpression(pattern: #"(?is)(LyricContent\s*=\s*)(["'])(.*?)\2"#)
        let ns = text as NSString
        var normalized = text
        for match in matches(pattern, ns).reversed() {
            let value = group(match, 3, ns).replacingOccurrences(of: "\r\n", with: "&#10;").replacingOccurrences(of: "\n", with: "&#10;").replacingOccurrences(of: "\r", with: "&#10;")
            let mutable = NSMutableString(string: normalized)
            mutable.replaceCharacters(in: match.range(at: 3), with: value)
            normalized = mutable as String
        }
        let parser = XMLParser(data: Data(normalized.utf8))
        parser.shouldResolveExternalEntities = false
        parser.delegate = receiver
        return parser.parse() ? receiver.content ?? "" : ""
    }
}

nonisolated private final class LyricXMLReceiver: NSObject, XMLParserDelegate {
    var content: String?
    func parser(_ parser: XMLParser, didStartElement elementName: String, namespaceURI: String?,
                qualifiedName qName: String?, attributes attributeDict: [String: String]) {
        guard content == nil, elementName.lowercased().hasPrefix("lyric_") || elementName.lowercased() == "lyriccontent" else { return }
        content = attributeDict.first { $0.key.lowercased() == "lyriccontent" }?.value
    }
}

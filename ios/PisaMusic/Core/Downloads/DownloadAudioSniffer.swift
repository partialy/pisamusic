import Foundation
import CryptoKit

/// 音频容器嗅探与安全文件名工具（防止把 HTML/JSON 错误页当作音频落盘）。
nonisolated enum DownloadAudioSniffer {
    enum Result: Sendable {
        case audio(ext: String)
        case invalidPayload(String)
    }

    static func sniff(fileURL: URL, hintedExtension: String?) -> Result {
        guard let handle = try? FileHandle(forReadingFrom: fileURL) else {
            return .invalidPayload("下载文件无法读取")
        }
        defer { try? handle.close() }
        guard let header = try? handle.read(upToCount: 64), !header.isEmpty else {
            return .invalidPayload("下载文件为空")
        }
        let bytes = [UInt8](header)

        // 识别明显文本错误响应（HTML / JSON / XML）
        let trimmed = header.drop { $0 == 0x20 || $0 == 0x09 || $0 == 0x0D || $0 == 0x0A }
        if let prefix = String(data: Data(trimmed.prefix(16)), encoding: .utf8)?.lowercased() {
            if prefix.hasPrefix("{") || prefix.hasPrefix("[") || prefix.hasPrefix("<!doctype") || prefix.hasPrefix("<html") || prefix.hasPrefix("<?xml") {
                return .invalidPayload("下载响应不是有效的音频文件")
            }
        }

        if bytes.count >= 4 && bytes[0] == 0x66 && bytes[1] == 0x4C && bytes[2] == 0x61 && bytes[3] == 0x43 {
            return .audio(ext: "flac")
        }
        if bytes.count >= 3 && bytes[0] == 0x49 && bytes[1] == 0x44 && bytes[2] == 0x33 {
            return .audio(ext: "mp3")
        }
        if bytes.count >= 2 && bytes[0] == 0xFF && (bytes[1] & 0xE0) == 0xE0 {
            let layer = (bytes[1] >> 1) & 0x03
            return .audio(ext: layer == 0 ? "aac" : "mp3")
        }
        if bytes.count >= 8 && bytes[4] == 0x66 && bytes[5] == 0x74 && bytes[6] == 0x79 && bytes[7] == 0x70 {
            return .audio(ext: "m4a")
        }
        if bytes.count >= 4 && bytes[0] == 0x4F && bytes[1] == 0x67 && bytes[2] == 0x67 && bytes[3] == 0x53 {
            return .audio(ext: "ogg")
        }
        if bytes.count >= 12 && bytes[0] == 0x52 && bytes[1] == 0x49 && bytes[2] == 0x46 && bytes[3] == 0x46
            && bytes[8] == 0x57 && bytes[9] == 0x41 && bytes[10] == 0x56 && bytes[11] == 0x45 {
            return .audio(ext: "wav")
        }

        if let ext = normalizeExtension(hintedExtension) {
            return .audio(ext: ext)
        }
        return .audio(ext: "mp3")
    }

    static func normalizeExtension(_ raw: String?) -> String? {
        guard let raw else { return nil }
        let cleaned = raw.trimmingCharacters(in: CharacterSet(charactersIn: " .")).lowercased()
        let allowed: Set<String> = ["mp3", "flac", "m4a", "aac", "ogg", "opus", "wav", "ape", "alac"]
        return allowed.contains(cleaned) ? cleaned : nil
    }

    static func safeBaseName(title: String, artist: String) -> String {
        let raw = artist.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? title
            : "\(title) - \(artist)"
        var scalars: [UnicodeScalar] = []
        scalars.reserveCapacity(raw.unicodeScalars.count)
        let illegal = CharacterSet(charactersIn: "\\/:*?\"<>|").union(.controlCharacters)
        for scalar in raw.unicodeScalars {
            if illegal.contains(scalar) {
                scalars.append("_")
            } else {
                scalars.append(scalar)
            }
        }
        var name = String(String.UnicodeScalarView(scalars))
            .trimmingCharacters(in: .whitespacesAndNewlines)
        while name.hasSuffix(".") { name.removeLast() }
        name = name.trimmingCharacters(in: .whitespacesAndNewlines)
        while name.utf8.count > 150 { name.removeLast() }
        return name.isEmpty ? "music" : name
    }

    /// 音频与歌词按文件名主体占位，避免不同容器格式共用一个旁路文件。
    static func uniqueTarget(in directory: URL, baseName: String, ext: String, source: String, songID: String) throws -> URL {
        let existing = try FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)
        let stems = Set(existing.map { $0.deletingPathExtension().lastPathComponent.lowercased() })
        let primary = directory.appendingPathComponent("\(baseName).\(ext)")
        if !stems.contains(baseName.lowercased()) { return primary }
        let digest = SHA256.hash(data: Data(songID.utf8)).prefix(3).map { String(format: "%02x", $0) }.joined()
        let taggedBase = "\(baseName) [\(source)-\(digest)]"
        let tagged = directory.appendingPathComponent("\(taggedBase).\(ext)")
        if !stems.contains(taggedBase.lowercased()) { return tagged }
        var index = 2
        while true {
            let candidate = directory.appendingPathComponent("\(taggedBase)-\(index).\(ext)")
            if !stems.contains("\(taggedBase)-\(index)".lowercased()) { return candidate }
            index += 1
        }
    }

    static func renderLRC(from document: LyricDocument) -> String? {
        guard !document.lines.isEmpty else { return nil }
        var rows: [String] = []
        for line in document.lines {
            let totalMs = max(0, Int((line.time * 1000).rounded()))
            let minutes = totalMs / 60_000
            let seconds = (totalMs % 60_000) / 1000
            let centis = (totalMs % 1000) / 10
            let stamp = String(format: "[%02d:%02d.%02d]", minutes, seconds, centis)
            rows.append("\(stamp)\(line.text)")
        }
        return rows.joined(separator: "\n")
    }
}

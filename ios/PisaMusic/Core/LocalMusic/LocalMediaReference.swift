import Foundation

/// 持久化相对路径，避免系统重新分配应用沙盒后队列路径失效。
nonisolated struct LocalMediaReference: Codable, Hashable, Sendable {
    let relativePath: String
    let format: String
    let size: Int64
    let bitrate: Int?
    let sampleRate: Int?
    let bitDepth: Int?
    let hasLyrics: Bool

    var badge: String { format }
    var detail: String {
        var parts = [format]
        if let sampleRate, sampleRate > 0 { parts.append(String(format: "%g kHz", Double(sampleRate) / 1000)) }
        if let bitDepth, bitDepth > 0 { parts.append("\(bitDepth) bit") }
        if let bitrate, bitrate > 0 { parts.append("\(bitrate) kbps") }
        if size > 0 { parts.append(ByteCountFormatter.string(fromByteCount: size, countStyle: .file)) }
        return parts.joined(separator: " · ")
    }

    var fileURL: URL? { LocalMediaPaths.file(relativePath, under: LocalMediaPaths.documents) }
    var lyricURL: URL? {
        guard hasLyrics, let url = fileURL else { return nil }
        let relative = (relativePath as NSString).deletingPathExtension + ".lrc"
        let expected = url.deletingPathExtension().appendingPathExtension("lrc")
        return LocalMediaPaths.file(relative, under: LocalMediaPaths.documents) == expected ? expected : nil
    }
}

nonisolated enum LocalMediaPaths {
    static var documents: URL { FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0] }
    static var support: URL { FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("PisaMusicLocal", isDirectory: true) }
    static var artworkDirectory: URL { support.appendingPathComponent("Artwork", isDirectory: true) }

    static func file(_ relative: String, under root: URL) -> URL? {
        let parts = relative.split(separator: "/", omittingEmptySubsequences: false)
        guard !relative.isEmpty, !relative.hasPrefix("/"), !parts.contains(where: { $0.isEmpty || $0 == "." || $0 == ".." }) else { return nil }
        let base = root.standardizedFileURL.resolvingSymlinksInPath()
        let url = base.appendingPathComponent(relative).standardizedFileURL
        guard url.resolvingSymlinksInPath().path == url.path, url.path.hasPrefix(base.path + "/") else { return nil }
        return url
    }

    static func artwork(_ id: String) -> URL? {
        guard id.range(of: "^[a-f0-9]{64}$", options: .regularExpression) != nil else { return nil }
        return file(id + ".jpg", under: artworkDirectory)
    }

    static func permitsArtwork(_ url: URL) -> Bool {
        url.isFileURL && artwork(url.deletingPathExtension().lastPathComponent)?.path == url.standardizedFileURL.path
    }
}

nonisolated struct LocalMediaRecord: Codable, Sendable, Equatable {
    let id: String
    let media: LocalMediaReference
    let title: String
    let artist: String
    let album: String
    let duration: Double
    let modified: Date
    let artworkID: String?
}

nonisolated struct LocalLibrarySnapshot: Codable, Sendable, Equatable {
    var records: [LocalMediaRecord] = []
    var excluded: Set<String> = []
}

nonisolated struct LocalScanResult: Sendable {
    let snapshot: LocalLibrarySnapshot
    let skipped: Int
    var imported: Int = 0
}

import Foundation
import CryptoKit

/// 应用级文件曲库，串行维护索引；源文件来自用户选择或应用文档目录。
actor LocalMusicLibrary {
    private let documents: URL
    private let support: URL
    private var loaded: LocalLibrarySnapshot?
    private var indexURL: URL { support.appendingPathComponent("index.json") }
    private var importDirectory: URL { documents.appendingPathComponent("音乐", isDirectory: true) }
    private var artworkDirectory: URL { support.appendingPathComponent("Artwork", isDirectory: true) }

    init(documents: URL = LocalMediaPaths.documents, support: URL = LocalMediaPaths.support) {
        self.documents = documents.standardizedFileURL.resolvingSymlinksInPath()
        self.support = support
    }

    func load() throws -> LocalLibrarySnapshot {
        try prepare()
        if let loaded { return loaded }
        let snapshot: LocalLibrarySnapshot
        if FileManager.default.fileExists(atPath: indexURL.path) {
            let data = try Data(contentsOf: indexURL)
            do { snapshot = try JSONDecoder().decode(LocalLibrarySnapshot.self, from: data) }
            catch is DecodingError {
                try data.write(to: support.appendingPathComponent("index-invalid-\(UUID().uuidString).json"), options: .atomic)
                snapshot = .init()
            }
        } else { snapshot = .init() }
        loaded = snapshot
        return snapshot
    }

    func scan() async throws -> LocalScanResult {
        let previous = try load()
        let cached = Dictionary(previous.records.map { ($0.media.relativePath, $0) }, uniquingKeysWith: { first, _ in first })
        var records: [LocalMediaRecord] = []
        var skipped = 0
        for url in LocalMediaScanner.files(under: documents) {
            try Task.checkCancellation()
            guard let relative = LocalMediaScanner.relativePath(url, root: documents),
                  !previous.excluded.contains(relative), let values = try? url.resourceValues(forKeys: LocalMediaScanner.resourceKeys),
                  let size = values.fileSize, let modified = values.contentModificationDate else { continue }
            let lyric = url.deletingPathExtension().appendingPathExtension("lrc")
            let hasLyrics = FileManager.default.fileExists(atPath: lyric.path) && lyric.resolvingSymlinksInPath() == lyric.standardizedFileURL
            if let entry = cached[relative], entry.media.size == Int64(size), entry.modified == modified, entry.media.hasLyrics == hasLyrics,
               entry.artworkID.map({ FileManager.default.fileExists(atPath: artworkDirectory.appendingPathComponent($0 + ".jpg").path) }) ?? true {
                records.append(entry); continue
            }
            do {
                if let record = try await LocalMediaScanner.record(url: url, relative: relative, size: Int64(size), modified: modified, artworkDirectory: artworkDirectory) {
                    records.append(record)
                } else { skipped += 1 }
            } catch is CancellationError { throw CancellationError() }
            catch { skipped += 1 }
        }
        try Task.checkCancellation()
        // 保留用户在扫描期间已经移除的条目。
        let excluded = loaded?.excluded ?? previous.excluded
        let snapshot = LocalLibrarySnapshot(records: records.filter { !excluded.contains($0.media.relativePath) }, excluded: excluded)
        if snapshot != loaded { try save(snapshot) }
        return .init(snapshot: snapshot, skipped: skipped)
    }

    func importSources(_ urls: [URL]) async throws -> LocalScanResult {
        _ = try load()
        var imported = 0
        var failures = 0
        for url in urls {
            try Task.checkCancellation()
            let access = url.startAccessingSecurityScopedResource()
            defer { if access { url.stopAccessingSecurityScopedResource() } }
            let coordinator = NSFileCoordinator()
            var coordinationError: NSError?
            var operationError: Error?
            coordinator.coordinate(readingItemAt: url, options: [], error: &coordinationError) { readable in
                do {
                    let values = try readable.resourceValues(forKeys: LocalMediaScanner.resourceKeys)
                    let isDirectory = values.isDirectory == true
                    if readable.standardizedFileURL.resolvingSymlinksInPath().path == documents.path || LocalMediaScanner.relativePath(readable, root: documents) != nil {
                        let files = isDirectory ? LocalMediaScanner.files(under: readable) : [readable]
                        var snapshot = try load()
                        for file in files {
                            if let relative = LocalMediaScanner.relativePath(file, root: documents) { snapshot.excluded.remove(relative) }
                        }
                        try save(snapshot)
                    } else if isDirectory {
                        let target = importDirectory.appendingPathComponent(readable.lastPathComponent, isDirectory: true)
                        for file in LocalMediaScanner.files(under: readable) {
                            try Task.checkCancellation()
                            guard let relative = LocalMediaScanner.relativePath(file, root: readable) else { continue }
                            do { if try copyAudio(file, into: target.appendingPathComponent(relative).deletingLastPathComponent()) { imported += 1 } }
                            catch { failures += 1 }
                        }
                    } else if LocalMediaScanner.isAudioCandidate(readable) {
                        if try copyAudio(readable, into: importDirectory) { imported += 1 }
                    } else { failures += 1 }
                } catch { operationError = error }
            }
            if operationError != nil || coordinationError != nil { failures += 1 }
        }
        var result = try await scan()
        result.imported = imported
        return .init(snapshot: result.snapshot, skipped: result.skipped + failures, imported: imported)
    }

    /// 仅移除索引，文件仍可在系统文件 App 中管理，重新导入可恢复。
    func remove(paths: Set<String>) throws -> LocalLibrarySnapshot {
        var snapshot = try load()
        snapshot.excluded.formUnion(paths)
        snapshot.records.removeAll { paths.contains($0.media.relativePath) }
        try save(snapshot)
        return snapshot
    }

    private func prepare() throws {
        try FileManager.default.createDirectory(at: importDirectory, withIntermediateDirectories: true)
        try FileManager.default.createDirectory(at: artworkDirectory, withIntermediateDirectories: true)
    }

    private func save(_ snapshot: LocalLibrarySnapshot) throws {
        try JSONEncoder().encode(snapshot).write(to: indexURL, options: .atomic)
        loaded = snapshot
    }

    private func copyAudio(_ source: URL, into directory: URL) throws -> Bool {
        let manager = FileManager.default
        let sourceValues = try source.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey])
        guard sourceValues.isRegularFile == true, sourceValues.isSymbolicLink != true else { throw CocoaError(.fileReadInvalidFileName) }
        guard let relativeDirectory = LocalMediaScanner.relativePath(directory, root: documents),
              let safeDirectory = LocalMediaPaths.file(relativeDirectory, under: documents) else { throw CocoaError(.fileWriteInvalidFileName) }
        try manager.createDirectory(at: safeDirectory, withIntermediateDirectories: true)
        let original = safeDirectory.appendingPathComponent(source.lastPathComponent)
        var target = original
        var suffix = 2
        var copied = false
        while manager.fileExists(atPath: target.path) {
            if let relative = LocalMediaScanner.relativePath(target, root: documents), LocalMediaPaths.file(relative, under: documents)?.path == target.path, try sameFile(source, target) { break }
            target = safeDirectory.appendingPathComponent(source.deletingPathExtension().lastPathComponent + " (\(suffix))").appendingPathExtension(source.pathExtension)
            suffix += 1
        }
        guard let relative = LocalMediaScanner.relativePath(target, root: documents),
              let safeTarget = LocalMediaPaths.file(relative, under: documents) else { throw CocoaError(.fileWriteInvalidFileName) }
        if !manager.fileExists(atPath: safeTarget.path) {
            try atomicCopy(source, to: safeTarget)
            copied = true
        }
        let sidecar = source.deletingPathExtension().appendingPathExtension("lrc")
        let destination = safeTarget.deletingPathExtension().appendingPathExtension("lrc")
        if manager.fileExists(atPath: sidecar.path), !manager.fileExists(atPath: destination.path),
           (try? sidecar.resourceValues(forKeys: [.isSymbolicLinkKey]).isSymbolicLink) != true {
            try? atomicCopy(sidecar, to: destination)
        }
        if var snapshot = loaded, snapshot.excluded.remove(relative) != nil { try save(snapshot) }
        return copied
    }

    private func atomicCopy(_ source: URL, to target: URL) throws {
        let temporary = target.deletingLastPathComponent().appendingPathComponent(".\(UUID().uuidString).importing")
        defer { try? FileManager.default.removeItem(at: temporary) }
        try FileManager.default.copyItem(at: source, to: temporary)
        try Task.checkCancellation()
        try FileManager.default.moveItem(at: temporary, to: target)
    }

    private func sameFile(_ a: URL, _ b: URL) throws -> Bool {
        if a.standardizedFileURL.resolvingSymlinksInPath() == b.standardizedFileURL.resolvingSymlinksInPath() { return true }
        guard try a.resourceValues(forKeys: [.fileSizeKey]).fileSize == b.resourceValues(forKeys: [.fileSizeKey]).fileSize else { return false }
        return try digest(a) == digest(b)
    }

    private func digest(_ url: URL) throws -> SHA256.Digest {
        let handle = try FileHandle(forReadingFrom: url)
        defer { try? handle.close() }
        var hash = SHA256()
        while let chunk = try handle.read(upToCount: 1_048_576), !chunk.isEmpty {
            try Task.checkCancellation()
            hash.update(data: chunk)
        }
        return hash.finalize()
    }
}

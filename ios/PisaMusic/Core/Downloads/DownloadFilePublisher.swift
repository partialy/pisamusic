import Foundation

nonisolated struct PublishedDownload: Sendable {
    let relativePath: String
    let lyricRelativePath: String?
    let fileSize: Int64
}

/// 串行分配同名音频和旁路歌词的文件名，发布过程中保留已有文件。
actor DownloadFilePublisher {
    func publish(staging: URL, directory: URL, root: URL, task: DownloadTaskRecord,
                 extensionHint: String?, lyrics: String?) throws -> PublishedDownload {
        try Task.checkCancellation()
        let ext: String
        switch DownloadAudioSniffer.sniff(fileURL: staging, hintedExtension: extensionHint) {
        case .audio(let detected): ext = detected
        case .invalidPayload(let reason):
            try? FileManager.default.removeItem(at: staging)
            throw SongDownloadError.unavailable(reason)
        }
        let fm = FileManager.default
        let attributes = try fm.attributesOfItem(atPath: staging.path)
        guard let size = (attributes[.size] as? NSNumber)?.int64Value, size > 0 else {
            throw DownloadTransferError.ioFailed
        }
        try fm.createDirectory(at: directory, withIntermediateDirectories: true)
        let name = DownloadAudioSniffer.safeBaseName(title: task.title, artist: task.artist)
        let audio = try DownloadAudioSniffer.uniqueTarget(in: directory, baseName: name, ext: ext,
                                                           source: task.source, songID: task.songID)
        let sidecar = audio.deletingPathExtension().appendingPathExtension("lrc")
        guard let relativePath = LocalMediaScanner.relativePath(audio, root: root) else {
            throw DownloadTransferError.ioFailed
        }
        try fm.moveItem(at: staging, to: audio)
        var lyricPath: String?
        do {
            if let lyrics, let path = LocalMediaScanner.relativePath(sidecar, root: root) {
                do {
                    try Data(lyrics.utf8).write(to: sidecar, options: .withoutOverwriting)
                    lyricPath = path
                } catch {
                    // 歌词写入失败时仍保留已完整下载的音频。
                }
            }
            try Task.checkCancellation()
            return .init(relativePath: relativePath, lyricRelativePath: lyricPath, fileSize: size)
        } catch {
            if lyricPath != nil { try? fm.removeItem(at: sidecar) }
            try? fm.removeItem(at: audio)
            throw error
        }
    }

    func remove(audio: [URL], lyrics: [URL], staging: [URL]) {
        let fm = FileManager.default
        for file in staging { try? fm.removeItem(at: file) }
        for file in Set(audio) { try? fm.removeItem(at: file) }
        for file in Set(lyrics) {
            let stem = file.deletingPathExtension().lastPathComponent
            guard let siblings = try? fm.contentsOfDirectory(at: file.deletingLastPathComponent(),
                                                            includingPropertiesForKeys: nil),
                  !siblings.contains(where: {
                      $0.deletingPathExtension().lastPathComponent.caseInsensitiveCompare(stem) == .orderedSame
                          && DownloadAudioSniffer.normalizeExtension($0.pathExtension) != nil
                  }) else { continue }
            try? fm.removeItem(at: file)
        }
    }
}

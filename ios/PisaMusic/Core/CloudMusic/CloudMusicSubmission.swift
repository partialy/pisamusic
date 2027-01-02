import Foundation

struct CloudMusicMetadata {
    var title: String
    var artist: String
    var album: String
    var durationSeconds: String

    init(track: CloudMusicTrack) {
        title = track.title
        artist = track.artist ?? ""
        album = track.album ?? ""
        if let duration = track.durationMs, duration.isFinite, duration > 0 {
            durationSeconds = String(format: "%.3f", duration / 1000)
        } else { durationSeconds = "" }
    }

    fileprivate func validated() throws -> MetadataRequest {
        let title = title.trimmingCharacters(in: .whitespacesAndNewlines)
        let artist = artist.trimmingCharacters(in: .whitespacesAndNewlines)
        let album = album.trimmingCharacters(in: .whitespacesAndNewlines)
        guard (1...200).contains(title.utf16.count), (1...300).contains(artist.utf16.count),
              album.utf16.count <= 200, let duration = Double(durationSeconds.replacingOccurrences(of: ",", with: ".")),
              duration.isFinite, duration >= 0.001, duration <= 86_400 else {
            throw CloudMusicSubmissionError.invalidMetadata
        }
        return .init(title: title, artist: artist, album: album, durationMs: Int((duration * 1000).rounded()))
    }
}

enum CloudMusicSubmissionError: LocalizedError {
    case invalidFile, invalidMetadata
    var errorDescription: String? {
        switch self {
        case .invalidFile: "文件格式或大小不符合投稿要求"
        case .invalidMetadata: "请检查歌名、歌手、专辑长度和歌曲时长"
        }
    }
}

private struct MetadataRequest: Encodable {
    let title: String
    let artist: String
    let album: String
    let durationMs: Int
}

struct CloudMusicSubmissionFiles {
    let audio: URL
    var cover: URL?
    var lyrics: URL?
}

extension CloudMusicRepository {
    func prepareSubmission(_ files: CloudMusicSubmissionFiles, credentials: @escaping () throws -> APIRequestCredentials) async throws -> CloudMusicTrack {
        let urls = [files.audio, files.cover, files.lyrics].compactMap { $0 }
        let accessed = urls.filter { $0.startAccessingSecurityScopedResource() }
        defer { accessed.forEach { $0.stopAccessingSecurityScopedResource() } }

        let audio = try asset(files.audio, mimes: [
            "mp3": "audio/mpeg", "flac": "audio/flac", "m4a": "audio/mp4", "mp4": "audio/mp4",
            "aac": "audio/aac", "ogg": "audio/ogg", "opus": "audio/opus", "wav": "audio/wav",
        ], maxBytes: 500 * 1024 * 1024)
        let lyrics = try files.lyrics.map { try asset($0, mimes: [
            "lrc": "text/plain", "txt": "text/plain", "krc": "application/octet-stream", "yrc": "text/plain",
        ], maxBytes: 2 * 1024 * 1024) }
        let cover = if let url = files.cover { try await compressedCover(url) } else { nil as StorageAsset? }

        let auth = try credentials()
        let draft: SubmissionSession = try await system.request(.post, path: "/api/cloud-music/submit/upload-sessions",
            body: SessionRequest(audio: .init(audio), cover: cover.map(FileDeclaration.init), lyrics: lyrics.map(FileDeclaration.init)),
            credentials: auth)
        var pending = draft.tickets.map(\.ticket.sessionId).filter { UUID(uuidString: $0) != nil }
        do {
            guard draft.track.validID else { throw APIError.invalidResponse }
            var assets = ["audio": audio]
            assets["cover-uploaded"] = cover
            assets["lyrics"] = lyrics
            let values = Dictionary(draft.tickets.map { ($0.kind, $0.ticket) }, uniquingKeysWith: { first, _ in first })
            guard Set(values.keys) == Set(assets.keys), values.count == draft.tickets.count else { throw APIError.invalidResponse }

            let uploader = StorageObjectUploader(environment: system.environment)
            var track = draft.track
            for kind in ["audio", "cover-uploaded", "lyrics"] {
                guard let asset = assets[kind], let ticket = values[kind] else { continue }
                _ = try credentials()
                try await uploader.upload(asset, ticket: ticket) { numbers in
                    try await self.system.request(.post, path: "/api/storage/uploads/\(ticket.sessionId)/parts",
                        body: PartsRequest(partNumbers: numbers), credentials: try credentials())
                }
                track = try await system.request(.post, path: "/api/cloud-music/submit/\(draft.track.uuid)/assets/\(kind)/complete",
                    body: EmptyAPIRequest(), credentials: try credentials())
                guard track.uuid == draft.track.uuid else { throw APIError.invalidResponse }
                pending.removeAll { $0 == ticket.sessionId }
            }
            return track
        } catch {
            let sessions = pending
            let system = self.system
            // 清理此前已由当前账号创建但尚未确认的会话，取消父任务也可执行。
            Task {
                for id in sessions {
                    let _: EmptyAPIResponse? = try? await system.request(.post,
                        path: "/api/storage/uploads/\(id)/abort", body: EmptyAPIRequest(), credentials: auth)
                }
            }
            throw error
        }
    }

    func submit(_ track: CloudMusicTrack, metadata: CloudMusicMetadata, credentials: APIRequestCredentials) async throws {
        guard track.validID else { throw APIError.invalidRequest }
        let endpoint = track.status == "rejected" || track.status == "pending_review" ? "resubmit" : "save"
        let result: CloudMusicTrack = try await system.request(.post, path: "/api/cloud-music/submit/\(track.uuid)/\(endpoint)",
            body: try metadata.validated(), credentials: credentials)
        guard result.uuid == track.uuid, result.status == "pending_review" else { throw APIError.invalidResponse }
    }

    private func asset(_ url: URL, mimes: [String: String], maxBytes: Int) throws -> StorageAsset {
        let values = try url.resourceValues(forKeys: [.fileSizeKey, .isRegularFileKey, .isSymbolicLinkKey])
        let name = url.lastPathComponent
        guard values.isRegularFile == true, values.isSymbolicLink != true,
              let size = values.fileSize, (1...maxBytes).contains(size),
              let mime = mimes[url.pathExtension.lowercased()], !name.isEmpty else {
            throw CloudMusicSubmissionError.invalidFile
        }
        return .init(fileName: name, mimeType: mime, size: size, body: .file(url))
    }

    private func compressedCover(_ url: URL) async throws -> StorageAsset {
        let worker = Task.detached(priority: .utility) {
            let values = try url.resourceValues(forKeys: [.fileSizeKey, .isRegularFileKey, .isSymbolicLinkKey])
            guard values.isRegularFile == true, values.isSymbolicLink != true, let size = values.fileSize,
                  (1...32 * 1024 * 1024).contains(size) else { throw APIError.imageInvalid }
            return try UserImageCompression.compress(Data(contentsOf: url, options: .mappedIfSafe), policy: .cloudCover)
        }
        let image = try await withTaskCancellationHandler { try await worker.value } onCancel: { worker.cancel() }
        return .init(fileName: image.fileName, mimeType: image.mimeType, size: image.data.count, body: .data(image.data))
    }

    private struct FileDeclaration: Encodable {
        let fileName: String
        let fileSize: Int
        let mimeType: String
        init(_ asset: StorageAsset) {
            fileName = asset.fileName
            fileSize = asset.size
            mimeType = asset.mimeType
        }
    }
    private struct SessionRequest: Encodable {
        let audio: FileDeclaration
        let cover: FileDeclaration?
        let lyrics: FileDeclaration?
        let uploadProtocol = 2
    }
    private struct PartsRequest: Encodable { let partNumbers: [Int] }
    private struct SubmissionSession: Decodable {
        let track: CloudMusicTrack
        let tickets: [CloudTicket]
    }
    private struct CloudTicket: Decodable {
        let kind: String
        let ticket: StorageUploadTicket
        private enum CodingKeys: String, CodingKey { case kind }
        init(from decoder: Decoder) throws {
            kind = try decoder.container(keyedBy: CodingKeys.self).decode(String.self, forKey: .kind)
            ticket = try StorageUploadTicket(from: decoder)
        }
    }
}

import Foundation
import Observation

struct DownloadEnqueueResult {
    var added = 0
    var skippedExisting = 0
    var failed = 0

    func message(isSingle: Bool) -> PisaMessage {
        if isSingle {
            if added > 0 { return .init("已添加到下载队列", tone: .success) }
            if skippedExisting > 0 { return .init("歌曲已在下载队列中或已下载", tone: .info) }
            return .init("加入下载队列失败，请重试", tone: .error)
        }
        return .init("加入队列 \(added) 项，跳过 \(skippedExisting) 项，失败 \(failed) 项", tone: added > 0 ? .success : .info)
    }
}

/// 应用级下载调度器：2 并发 FIFO、Range 断点续传、容器嗅探、歌词旁路文件与本地曲库关联。
@Observable
final class DownloadManager {
    private let api: SongDownloadAPI
    private let database: DownloadTaskDatabase
    private let environment: APIEnvironment
    private let bootstrapStore: AppBootstrapStore
    private let lyrics: LyricRepository
    private let account: AccountSessionStore
    private let localMusic: LocalMusicStore
    private let qualityRepository: SongQualityRepository
    private let maxConcurrent = 2

    private(set) var tasks: [DownloadTaskRecord] = []
    private(set) var loaded = false
    var quotaAlert: SongDownloadQuotaPresentation?

    @ObservationIgnored private var runningTasks: [String: Task<Void, Never>] = [:]
    @ObservationIgnored private var lastPersistedAt: [String: Date] = [:]
    @ObservationIgnored private var lastPersistedProgress: [String: Double] = [:]
    @ObservationIgnored private var restored = false
    @ObservationIgnored private var onMessage: ((PisaMessage) -> Void)?

    private var stagingDirectory: URL {
        URL.applicationSupportDirectory.appendingPathComponent("PisaMusicDownloads/Staging", isDirectory: true)
    }

    private var downloadsDirectory: URL {
        LocalMediaPaths.documents.appendingPathComponent("下载", isDirectory: true)
    }

    init(
        api: SongDownloadAPI,
        database: DownloadTaskDatabase = .shared,
        environment: APIEnvironment,
        bootstrapStore: AppBootstrapStore,
        lyrics: LyricRepository,
        account: AccountSessionStore,
        localMusic: LocalMusicStore,
        qualityRepository: SongQualityRepository
    ) {
        self.api = api
        self.database = database
        self.environment = environment
        self.bootstrapStore = bootstrapStore
        self.lyrics = lyrics
        self.account = account
        self.localMusic = localMusic
        self.qualityRepository = qualityRepository
    }

    /// 供下载弹层查询任意曲目可用音质，仅校验账号代际，不受当前播放曲目限制。
    func qualities(for track: TrackSummary) async throws -> SongQualityCatalog {
        let identity = account.playbackIdentity
        let result = try await qualityRepository.qualities(for: track, identity: identity)
        try Task.checkCancellation()
        let active = account.playbackIdentity
        guard active.userID == identity.userID, active.generation == identity.generation else {
            throw CancellationError()
        }
        guard let source = track.syncSource,
              let tiers = bootstrapStore.configuration?.musicSources?.qualities?[source],
              !tiers.isEmpty else {
            return result
        }
        let nonDownloadable = Set(tiers.filter { $0.downloadable == false }.map(\.key))
        guard !nonDownloadable.isEmpty else { return result }
        let filtered = result.options.filter { !nonDownloadable.contains($0.key) }
        return .init(options: filtered, notice: filtered.isEmpty ? "当前歌曲暂无可下载音质" : result.notice, canRetry: result.canRetry)
    }

    func setMessageHandler(_ handler: @escaping (PisaMessage) -> Void) {
        onMessage = handler
    }

    var activeTasks: [DownloadTaskRecord] {
        tasks.filter { $0.status != .completed }
    }

    var completedTasks: [DownloadTaskRecord] {
        tasks.filter { $0.status == .completed }
    }

    var activeCount: Int {
        tasks.filter { $0.status.isActive }.count
    }

    var completedCount: Int {
        completedTasks.count
    }

    func restore() async {
        guard !restored else { return }
        restored = true
        try? FileManager.default.createDirectory(at: stagingDirectory, withIntermediateDirectories: true)
        try? FileManager.default.createDirectory(at: downloadsDirectory, withIntermediateDirectories: true)
        do {
            var records = try await database.list(environment: environment.rawValue)
            var reset: [DownloadTaskRecord] = []
            for index in records.indices {
                if records[index].status == .preparing || records[index].status == .downloading || records[index].status == .processing {
                    records[index].status = .paused
                    records[index].pauseReason = "应用已重启，可点击继续"
                    records[index].updatedAt = .now
                    reset.append(records[index])
                }
            }
            if !reset.isEmpty { try? await database.upsertMany(reset) }
            tasks = records
            loaded = true
            pumpQueue()
        } catch {
            loaded = true
        }
    }

    func downloadedQualities(for track: TrackSummary) -> Set<String> {
        guard let source = track.syncSource, let id = track.syncID else { return [] }
        return Set(tasks.filter {
            $0.status == .completed && $0.source == source && $0.songID == id && $0.fileURL.map { FileManager.default.fileExists(atPath: $0.path) } == true
        }.map(\.effectiveQualityKey))
    }

    func hasActiveOrCompleted(source: String, songID: String, qualityKey: String) -> Bool {
        tasks.contains { record in
            guard record.source == source && record.songID == songID && record.status != .cancelled && record.status != .failed else { return false }
            if record.status == .completed {
                let exists = record.fileURL.map { FileManager.default.fileExists(atPath: $0.path) } == true
                return exists && (record.qualityKey == qualityKey || record.effectiveQualityKey == qualityKey)
            }
            return record.qualityKey == qualityKey
        }
    }

    func prepareAndEnqueue(selections: [(track: TrackSummary, qualityKey: String, qualityLabel: String?)]) async -> DownloadEnqueueResult {
        await restore()
        var result = DownloadEnqueueResult()
        var seen = Set<String>()
        var pending: [(track: TrackSummary, taskID: String, qualityKey: String, qualityLabel: String?)] = []

        for item in selections {
            guard let source = item.track.syncSource, let id = item.track.syncID, !id.isEmpty,
                  SongDownloadPrecheck.blockedMessage(for: item.track, bootstrap: bootstrapStore.configuration) == nil else {
                result.failed += 1
                continue
            }
            let dedupKey = "\(source)|\(id)|\(item.qualityKey)"
            guard seen.insert(dedupKey).inserted, !hasActiveOrCompleted(source: source, songID: id, qualityKey: item.qualityKey) else {
                result.skippedExisting += 1
                continue
            }
            pending.append((item.track, UUID().uuidString.lowercased(), item.qualityKey, item.qualityLabel))
        }

        guard !pending.isEmpty else { return result }

        let protocolVersion = bootstrapStore.configuration?.downloadProtocolVersion == 3 ? 3 : 2
        let batchID = UUID().uuidString.lowercased()
        let prepareItems = pending.compactMap { entry -> SongDownloadPrepareItem? in
            guard let source = entry.track.syncSource, let id = entry.track.syncID else { return nil }
            let durationMs = entry.track.duration.isFinite && entry.track.duration > 0 ? Int64((entry.track.duration * 1000).rounded()) : nil
            return SongDownloadPrepareItem(
                taskId: entry.taskID,
                source: source,
                songId: id,
                name: entry.track.title,
                singer: entry.track.artist,
                album: entry.track.album,
                cover: entry.track.artworkReference?.raw ?? entry.track.remoteArtworkURL?.absoluteString,
                durationMs: durationMs,
                qualityKey: entry.qualityKey,
                extra: MusicSource(rawValue: source)?.playbackFields(entry.track.musicServiceExtra)
            )
        }

        do {
            let response = try await api.prepare(
                batchID: batchID,
                items: prepareItems,
                protocolVersion: protocolVersion,
                identity: account.playbackIdentity
            )
            guard response.allowed else {
                quotaAlert = .make(quota: response.quota, reason: response.reason)
                return result
            }
            let resolvedBatch = response.batchId ?? batchID
            let now = Date()
            var newRecords: [DownloadTaskRecord] = []
            for entry in pending {
                guard let source = entry.track.syncSource, let id = entry.track.syncID else { continue }
                let record = DownloadTaskRecord(
                    id: entry.taskID,
                    environment: environment.rawValue,
                    source: source,
                    songID: id,
                    title: entry.track.title,
                    artist: entry.track.artist,
                    album: entry.track.album,
                    coverURL: entry.track.artworkReference?.raw ?? entry.track.remoteArtworkURL?.absoluteString,
                    duration: entry.track.duration,
                    qualityKey: entry.qualityKey,
                    qualityLabel: entry.qualityLabel,
                    extra: MusicSource(rawValue: source)?.playbackFields(entry.track.musicServiceExtra),
                    status: .queued,
                    progress: 0,
                    downloadedBytes: 0,
                    totalBytes: 0,
                    errorMessage: nil,
                    pauseReason: nil,
                    batchID: resolvedBatch,
                    protocolVersion: protocolVersion,
                    actualSource: nil,
                    actualSongID: nil,
                    actualQualityKey: nil,
                    resourceIdentity: nil,
                    downgraded: false,
                    resumeETag: nil,
                    resumeLastModified: nil,
                    resumeTotalBytes: nil,
                    stagingFile: nil,
                    relativePath: nil,
                    lyricRelativePath: nil,
                    fileSize: nil,
                    createdAt: now,
                    updatedAt: now,
                    completedAt: nil
                )
                newRecords.append(record)
            }
            try await database.upsertMany(newRecords)
            tasks.insert(contentsOf: newRecords.reversed(), at: 0)
            result.added = newRecords.count
            pumpQueue()
        } catch let error as SongDownloadError {
            if case .quotaExceeded(let quota, let reason) = error {
                quotaAlert = .make(quota: quota, reason: reason)
            } else {
                onMessage?(.init(error.localizedDescription, tone: .error))
            }
            result.failed += pending.count
        } catch {
            onMessage?(.init(error.localizedDescription, tone: .error))
            result.failed += pending.count
        }
        return result
    }

    func fetchCurrentQuota() async {
        do {
            let snapshot = try await api.quota(identity: account.playbackIdentity)
            quotaAlert = .info(quota: snapshot)
        } catch {
            onMessage?(.init(error.localizedDescription, tone: .error))
        }
    }

    func pause(taskID: String) {
        guard let index = tasks.firstIndex(where: { $0.id == taskID }), tasks[index].status.canPause else { return }
        tasks[index].status = .paused
        tasks[index].pauseReason = "已暂停"
        tasks[index].updatedAt = .now
        runningTasks[taskID]?.cancel()
        runningTasks[taskID] = nil
        persist(tasks[index], force: true)
        pumpQueue()
    }

    func pauseAll() {
        var changed: [DownloadTaskRecord] = []
        for index in tasks.indices where tasks[index].status.canPause {
            tasks[index].status = .paused
            tasks[index].pauseReason = "已暂停"
            tasks[index].updatedAt = .now
            let id = tasks[index].id
            runningTasks[id]?.cancel()
            runningTasks[id] = nil
            changed.append(tasks[index])
        }
        if !changed.isEmpty {
            let batch = changed
            Task { try? await database.upsertMany(batch) }
        }
    }

    func resume(taskID: String) {
        guard let index = tasks.firstIndex(where: { $0.id == taskID }),
              tasks[index].status == .paused || tasks[index].status == .failed || tasks[index].status == .cancelled else { return }
        tasks[index].status = .queued
        tasks[index].errorMessage = nil
        tasks[index].pauseReason = nil
        tasks[index].updatedAt = .now
        persist(tasks[index], force: true)
        pumpQueue()
    }

    func resumeAll() {
        var changed: [DownloadTaskRecord] = []
        for index in tasks.indices where tasks[index].status == .paused || tasks[index].status == .failed {
            tasks[index].status = .queued
            tasks[index].errorMessage = nil
            tasks[index].pauseReason = nil
            tasks[index].updatedAt = .now
            changed.append(tasks[index])
        }
        if !changed.isEmpty {
            let batch = changed
            Task {
                try? await database.upsertMany(batch)
                pumpQueue()
            }
        }
    }

    func remove(taskID: String, deleteFile: Bool) {
        removeMany(taskIDs: [taskID], deleteFiles: deleteFile)
    }

    func removeMany(taskIDs: Set<String>, deleteFiles: Bool) {
        guard !taskIDs.isEmpty else { return }
        var removedRecords: [DownloadTaskRecord] = []
        for id in taskIDs {
            runningTasks[id]?.cancel()
            runningTasks[id] = nil
        }
        tasks.removeAll { record in
            if taskIDs.contains(record.id) {
                removedRecords.append(record)
                return true
            }
            return false
        }
        guard !removedRecords.isEmpty else { return }

        var deletedLinks: [String] = []
        var touchedLocal = false
        for removed in removedRecords {
            if let staging = removed.stagingFile {
                try? FileManager.default.removeItem(at: stagingDirectory.appendingPathComponent(staging))
            }
            if deleteFiles {
                if let relative = removed.relativePath {
                    if let url = LocalMediaPaths.file(relative, under: LocalMediaPaths.documents) {
                        try? FileManager.default.removeItem(at: url)
                    }
                    deletedLinks.append(relative)
                    touchedLocal = true
                }
                if let lyric = removed.lyricRelativePath,
                   let url = LocalMediaPaths.file(lyric, under: LocalMediaPaths.documents) {
                    try? FileManager.default.removeItem(at: url)
                }
            }
        }
        if !deletedLinks.isEmpty {
            database.deleteLinks(relativePaths: deletedLinks)
        }
        let idsToDelete = removedRecords.map(\.id)
        Task {
            try? await database.delete(ids: idsToDelete)
            if touchedLocal { _ = await localMusic.scan() }
        }
        pumpQueue()
    }

    func clearFinishedFailures() {
        let ids = Set(tasks.filter { $0.status == .failed || $0.status == .cancelled }.map(\.id))
        removeMany(taskIDs: ids, deleteFiles: false)
    }

    private func pauseQueuedForQuota(reason: String?) {
        let text = reason == "DAILY_DOWNLOAD_LIMIT_EXCEEDED" ? "已达单日下载上限" : "下载配额不足"
        var changed: [DownloadTaskRecord] = []
        for index in tasks.indices where tasks[index].status == .queued {
            tasks[index].status = .paused
            tasks[index].pauseReason = text
            tasks[index].updatedAt = .now
            changed.append(tasks[index])
        }
        if !changed.isEmpty {
            let batch = changed
            Task { try? await database.upsertMany(batch) }
        }
    }

    private func pumpQueue() {
        guard runningTasks.count < maxConcurrent else { return }
        let candidates = tasks
            .filter { $0.status == .queued && runningTasks[$0.id] == nil }
            .sorted { $0.createdAt < $1.createdAt }
        for task in candidates {
            guard runningTasks.count < maxConcurrent else { break }
            runningTasks[task.id] = Task { [weak self] in
                guard let self else { return }
                await self.execute(taskID: task.id)
                self.runningTasks[task.id] = nil
                self.pumpQueue()
            }
        }
    }

    private func execute(taskID: String) async {
        guard let initial = tasks.first(where: { $0.id == taskID }), initial.status == .queued else { return }
        var task = initial
        let identity = account.playbackIdentity
        task.status = .preparing
        task.errorMessage = nil
        task.pauseReason = nil
        task.updatedAt = .now
        update(task, forcePersist: true)

        do {
            // 旧任务若缺 batchID 先自动补一次预检
            if task.batchID == nil || task.batchID?.isEmpty == true {
                let batchID = UUID().uuidString.lowercased()
                let protocolVersion = bootstrapStore.configuration?.downloadProtocolVersion == 3 ? 3 : 2
                let item = SongDownloadPrepareItem(
                    taskId: task.id,
                    source: task.source,
                    songId: task.songID,
                    name: task.title,
                    singer: task.artist,
                    album: task.album,
                    cover: task.coverURL,
                    durationMs: task.duration.isFinite && task.duration > 0 ? Int64((task.duration * 1000).rounded()) : nil,
                    qualityKey: task.qualityKey,
                    extra: task.extra
                )
                let resp = try await api.prepare(batchID: batchID, items: [item], protocolVersion: protocolVersion, identity: identity)
                guard resp.allowed else {
                    task.status = .paused
                    task.pauseReason = resp.reason == "DAILY_DOWNLOAD_LIMIT_EXCEEDED" ? "已达单日下载上限" : "下载配额不足"
                    task.updatedAt = .now
                    update(task, forcePersist: true)
                    pauseQueuedForQuota(reason: resp.reason)
                    quotaAlert = .make(quota: resp.quota, reason: resp.reason)
                    return
                }
                task.batchID = resp.batchId ?? batchID
                task.protocolVersion = protocolVersion
                update(task, forcePersist: true)
            }

            try Task.checkCancellation()
            let stagingName = "\(task.id).part"
            task.stagingFile = stagingName
            let stagingURL = stagingDirectory.appendingPathComponent(stagingName)

            var urlAttempt = 0
            var resolvedLink: SongDownloadResolvedLink?
            while urlAttempt < 2 {
                try Task.checkCancellation()
                let link = try await api.resolveLink(task: task, identity: identity)
                resolvedLink = link
                task.actualSource = link.actualSource
                task.actualSongID = link.actualSongID
                task.actualQualityKey = link.actualQualityKey
                task.resourceIdentity = link.resourceIdentity
                task.downgraded = link.downgraded
                task.status = .downloading
                task.updatedAt = .now
                update(task, forcePersist: true)

                do {
                    let meta = try await DownloadStreamTransfer.download(
                        url: link.url,
                        to: stagingURL,
                        etag: task.resumeETag,
                        lastModified: task.resumeLastModified
                    ) { [weak self] progress in
                        Task { @MainActor [weak self] in
                            self?.applyProgress(taskID: taskID, progress: progress)
                        }
                    }
                    task.downloadedBytes = meta.downloadedBytes
                    task.totalBytes = meta.totalBytes
                    task.resumeETag = meta.etag
                    task.resumeLastModified = meta.lastModified
                    task.resumeTotalBytes = meta.totalBytes > 0 ? meta.totalBytes : nil
                    if meta.totalBytes > 0 {
                        task.progress = min(0.99, Double(meta.downloadedBytes) / Double(meta.totalBytes))
                    }
                    update(task, forcePersist: true)
                    break
                } catch DownloadTransferError.retryableLink where urlAttempt == 0 {
                    urlAttempt += 1
                    try? FileManager.default.removeItem(at: stagingURL)
                    task.downloadedBytes = 0
                    task.resumeETag = nil
                    task.resumeLastModified = nil
                    task.resumeTotalBytes = nil
                    task.progress = 0
                }
            }

            guard let resolvedLink else { throw SongDownloadError.invalidPayload }
            try Task.checkCancellation()

            task.status = .processing
            task.updatedAt = .now
            update(task, forcePersist: true)

            let finalResult: FinalizedFile
            do {
                finalResult = try await finalizeFile(stagingURL: stagingURL, task: task, link: resolvedLink)
            } catch let error as SongDownloadError {
                if case .unavailable = error {
                    // 错误响应体已删除，复位续传元信息以免下次重试对错误页发起 Range。
                    task.downloadedBytes = 0
                    task.totalBytes = 0
                    task.progress = 0
                    task.resumeETag = nil
                    task.resumeLastModified = nil
                    task.resumeTotalBytes = nil
                    task.stagingFile = nil
                }
                throw error
            }
            task.relativePath = finalResult.relativePath
            task.lyricRelativePath = finalResult.lyricRelativePath
            task.fileSize = finalResult.fileSize
            task.totalBytes = finalResult.fileSize
            task.downloadedBytes = finalResult.fileSize
            task.progress = 1.0
            task.stagingFile = nil
            task.status = .completed
            task.errorMessage = nil
            task.pauseReason = nil
            task.completedAt = .now
            task.updatedAt = .now
            update(task, forcePersist: true)

            let linkRecord = LocalMusicLinkRecord(
                relativePath: finalResult.relativePath,
                source: task.source.lowercased(),
                songID: task.songID,
                qualityKey: task.effectiveQualityKey,
                qualityLabel: task.effectiveQualityBadge,
                taskID: task.id,
                updatedAt: .now
            )
            try? await database.upsertLink(linkRecord)
            _ = await localMusic.scan()
        } catch is CancellationError {
            // 用户主动暂停或删除时状态已由调用方更新
        } catch let error as SongDownloadError {
            switch error {
            case .quotaExceeded(let quota, let reason):
                task.status = .paused
                task.pauseReason = reason == "DAILY_DOWNLOAD_LIMIT_EXCEEDED" ? "已达单日下载上限" : "下载配额不足"
                task.updatedAt = .now
                update(task, forcePersist: true)
                pauseQueuedForQuota(reason: reason)
                quotaAlert = .make(quota: quota, reason: reason)
            default:
                task.status = .failed
                task.errorMessage = error.localizedDescription
                task.updatedAt = .now
                update(task, forcePersist: true)
            }
        } catch {
            task.status = .failed
            task.errorMessage = DownloadTransferError.localizedMessage(for: error)
            task.updatedAt = .now
            update(task, forcePersist: true)
        }
    }

    private func applyProgress(taskID: String, progress: DownloadTransferProgress) {
        guard let index = tasks.firstIndex(where: { $0.id == taskID }),
              tasks[index].status == .downloading else { return }
        tasks[index].downloadedBytes = progress.downloadedBytes
        tasks[index].totalBytes = progress.totalBytes
        tasks[index].progress = progress.progress
        tasks[index].resumeETag = progress.etag
        tasks[index].resumeLastModified = progress.lastModified
        tasks[index].resumeTotalBytes = progress.totalBytes > 0 ? progress.totalBytes : nil
        tasks[index].updatedAt = .now
        persist(tasks[index], force: false)
    }

    private struct FinalizedFile: Sendable {
        let relativePath: String
        let lyricRelativePath: String?
        let fileSize: Int64
    }

    private func finalizeFile(stagingURL: URL, task: DownloadTaskRecord, link: SongDownloadResolvedLink) async throws -> FinalizedFile {
        let docs = LocalMediaPaths.documents
        let targetDir = downloadsDirectory
        let moved = try await Task.detached(priority: .utility) { () -> (URL, String, Int64) in
            let sniff = DownloadAudioSniffer.sniff(fileURL: stagingURL, hintedExtension: link.fileExtension)
            let ext: String
            switch sniff {
            case .audio(let detected): ext = detected
            case .invalidPayload(let reason):
                try? FileManager.default.removeItem(at: stagingURL)
                throw SongDownloadError.unavailable(reason)
            }
            let fm = FileManager.default
            try fm.createDirectory(at: targetDir, withIntermediateDirectories: true)
            let baseName = DownloadAudioSniffer.safeBaseName(title: task.title, artist: task.artist)
            let destination = DownloadAudioSniffer.uniqueTarget(
                in: targetDir, baseName: baseName, ext: ext, source: task.source, songID: task.songID
            )
            if fm.fileExists(atPath: destination.path) { try fm.removeItem(at: destination) }
            try fm.moveItem(at: stagingURL, to: destination)
            let size = (try? destination.resourceValues(forKeys: [.fileSizeKey]).fileSize).map(Int64.init) ?? 0
            let relative = LocalMediaScanner.relativePath(destination, root: docs) ?? "下载/\(destination.lastPathComponent)"
            return (destination, relative, size)
        }.value

        var lyricRelative: String?
        if PreferenceStore.shared.value(PreferenceKeys.downloadLyrics) {
            let originTrack = task.toTrackSummary
            var cleanTrack = originTrack
            cleanTrack.localMedia = nil
            if let doc = try? await lyrics.lyrics(for: cleanTrack),
               let content = DownloadAudioSniffer.renderLRC(from: doc) {
                let lrcURL = moved.0.deletingPathExtension().appendingPathExtension("lrc")
                let tempURL = lrcURL.deletingLastPathComponent().appendingPathComponent(".\(UUID().uuidString).lrc.part")
                let wrote = await Task.detached(priority: .utility) { () -> Bool in
                    do {
                        try content.data(using: .utf8)?.write(to: tempURL, options: .atomic)
                        if FileManager.default.fileExists(atPath: lrcURL.path) {
                            try FileManager.default.removeItem(at: lrcURL)
                        }
                        try FileManager.default.moveItem(at: tempURL, to: lrcURL)
                        return true
                    } catch {
                        try? FileManager.default.removeItem(at: tempURL)
                        return false
                    }
                }.value
                if wrote {
                    lyricRelative = LocalMediaScanner.relativePath(lrcURL, root: docs)
                }
            }
        }
        return FinalizedFile(relativePath: moved.1, lyricRelativePath: lyricRelative, fileSize: moved.2)
    }

    private func update(_ record: DownloadTaskRecord, forcePersist: Bool) {
        if let index = tasks.firstIndex(where: { $0.id == record.id }) {
            tasks[index] = record
        }
        persist(record, force: forcePersist)
    }

    private func persist(_ record: DownloadTaskRecord, force: Bool) {
        let now = Date()
        let lastTime = lastPersistedAt[record.id] ?? .distantPast
        let lastProg = lastPersistedProgress[record.id] ?? -1
        if force || now.timeIntervalSince(lastTime) >= 0.2 || abs(record.progress - lastProg) >= 0.01 {
            lastPersistedAt[record.id] = now
            lastPersistedProgress[record.id] = record.progress
            Task { try? await database.upsert(record) }
        }
    }
}

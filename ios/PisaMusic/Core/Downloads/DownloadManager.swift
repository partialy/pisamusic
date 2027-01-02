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
    private let files = DownloadFilePublisher()

    private struct Run {
        let attempt: UUID
        let task: Task<Void, Never>
        let accountGeneration: Int
        var transfer: UUID? = nil
    }

    private(set) var tasks: [DownloadTaskRecord] = []
    private(set) var loaded = false
    var quotaAlert: SongDownloadQuotaPresentation?

    @ObservationIgnored private var runningTasks: [String: Run] = [:]
    @ObservationIgnored private var lastPersistedAt: [String: Date] = [:]
    @ObservationIgnored private var lastPersistedProgress: [String: Double] = [:]
    @ObservationIgnored private var restoreTask: Task<Void, Never>?
    @ObservationIgnored private var preparingKeys = Set<String>()
    @ObservationIgnored private var observedAccountGeneration: Int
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
        observedAccountGeneration = account.identityGeneration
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
        guard !loaded else { return }
        if let restoreTask { await restoreTask.value; return }
        let work = Task { await loadRecords() }
        restoreTask = work
        await work.value
        restoreTask = nil
    }

    private func loadRecords() async {
        do {
            var records = try await database.list(environment: environment.rawValue)
            var reset: [DownloadTaskRecord] = []
            let owner = Self.batchOwner(account.playbackIdentity)
            for index in records.indices {
                if records[index].status == .queued, let oldOwner = records[index].batchOwner, oldOwner != owner {
                    records[index].status = .paused
                    records[index].pauseReason = Self.accountPauseMessage
                    records[index].updatedAt = .now
                    reset.append(records[index])
                }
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
        accountDidChange()
        let identity = account.playbackIdentity
        await restore()
        var result = DownloadEnqueueResult()
        guard identity.generation == account.identityGeneration, !Task.isCancelled else {
            result.failed = selections.count
            return result
        }
        var reserved = Set<String>()
        defer { preparingKeys.subtract(reserved) }
        var pending: [(track: TrackSummary, taskID: String, qualityKey: String, qualityLabel: String?)] = []

        for item in selections {
            guard let source = item.track.syncSource, let id = item.track.syncID, !id.isEmpty,
                  SongDownloadPrecheck.blockedMessage(for: item.track, bootstrap: bootstrapStore.configuration) == nil else {
                result.failed += 1
                continue
            }
            let dedupKey = "\(source)|\(id)|\(item.qualityKey)"
            guard !hasActiveOrCompleted(source: source, songID: id, qualityKey: item.qualityKey),
                  preparingKeys.insert(dedupKey).inserted else {
                result.skippedExisting += 1
                continue
            }
            reserved.insert(dedupKey)
            pending.append((item.track, UUID().uuidString.lowercased(), item.qualityKey, item.qualityLabel))
        }

        guard !pending.isEmpty else { return result }

        let protocolVersion = bootstrapStore.configuration?.downloadProtocolVersion == 3 ? 3 : 2
        let batchID = UUID().uuidString.lowercased()
        let prepareItems = pending.compactMap { entry -> SongDownloadPrepareItem? in
            guard let source = entry.track.syncSource, let id = entry.track.syncID else { return nil }
            let durationMs = Self.durationMillis(entry.track.duration)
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
                identity: identity
            )
            guard identity.generation == account.identityGeneration, !Task.isCancelled else { throw CancellationError() }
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
                    completedAt: nil,
                    batchOwner: Self.batchOwner(identity)
                )
                newRecords.append(record)
            }
            try await database.upsertMany(newRecords)
            if identity.generation != account.identityGeneration || Task.isCancelled {
                for index in newRecords.indices {
                    newRecords[index].status = .paused
                    newRecords[index].pauseReason = Self.accountPauseMessage
                }
                database.update(newRecords)
            }
            tasks.insert(contentsOf: newRecords.reversed(), at: 0)
            result.added = newRecords.count
            pumpQueue()
        } catch let error as SongDownloadError {
            if identity.generation != account.identityGeneration {
                result.failed += pending.count
                return result
            } else if case .quotaExceeded(let quota, let reason) = error {
                quotaAlert = .make(quota: quota, reason: reason)
            } else {
                onMessage?(.init(error.localizedDescription, tone: .error))
            }
            result.failed += pending.count
        } catch is CancellationError {
            result.failed += pending.count
        } catch {
            onMessage?(.init(error.localizedDescription, tone: .error))
            result.failed += pending.count
        }
        return result
    }

    func fetchCurrentQuota() async {
        let identity = account.playbackIdentity
        do {
            let snapshot = try await api.quota(identity: identity)
            guard identity.generation == account.identityGeneration else { return }
            quotaAlert = .info(quota: snapshot)
        } catch {
            guard identity.generation == account.identityGeneration else { return }
            onMessage?(.init(error.localizedDescription, tone: .error))
        }
    }

    func accountDidChange() {
        guard observedAccountGeneration != account.identityGeneration else { return }
        observedAccountGeneration = account.identityGeneration
        quotaAlert = nil
        var changed: [DownloadTaskRecord] = []
        for index in tasks.indices where tasks[index].status.isActive {
            tasks[index].status = .paused
            tasks[index].pauseReason = Self.accountPauseMessage
            tasks[index].updatedAt = .now
            runningTasks[tasks[index].id]?.task.cancel()
            changed.append(tasks[index])
        }
        database.update(changed)
    }

    private static let accountPauseMessage = "账号已切换，继续将使用当前账号的配额"

    private static func batchOwner(_ identity: PlaybackIdentity) -> String {
        identity.userID.map { "user:\($0)" } ?? "guest"
    }

    private static func durationMillis(_ value: Double) -> Int64? {
        guard value.isFinite, value > 0, value <= 86_400 else { return nil }
        return Int64((value * 1000).rounded())
    }

    func pause(taskID: String) {
        guard let index = tasks.firstIndex(where: { $0.id == taskID }), tasks[index].status.canPause else { return }
        tasks[index].status = .paused
        tasks[index].pauseReason = "已暂停"
        tasks[index].updatedAt = .now
        runningTasks[taskID]?.task.cancel()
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
            runningTasks[id]?.task.cancel()
            changed.append(tasks[index])
        }
        database.update(changed)
    }

    func resume(taskID: String) {
        accountDidChange()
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
        accountDidChange()
        var changed: [DownloadTaskRecord] = []
        for index in tasks.indices where tasks[index].status == .paused || tasks[index].status == .failed {
            tasks[index].status = .queued
            tasks[index].errorMessage = nil
            tasks[index].pauseReason = nil
            tasks[index].updatedAt = .now
            changed.append(tasks[index])
        }
        database.update(changed)
        pumpQueue()
    }

    func remove(taskID: String, deleteFile: Bool) {
        removeMany(taskIDs: [taskID], deleteFiles: deleteFile)
    }

    func removeMany(taskIDs: Set<String>, deleteFiles: Bool) {
        guard !taskIDs.isEmpty else { return }
        var removedRecords: [DownloadTaskRecord] = []
        let cancelled = taskIDs.compactMap { runningTasks[$0]?.task }
        cancelled.forEach { $0.cancel() }
        tasks.removeAll { record in
            if taskIDs.contains(record.id) {
                removedRecords.append(record)
                return true
            }
            return false
        }
        guard !removedRecords.isEmpty else { return }

        let ids = removedRecords.map(\.id)
        let paths = deleteFiles ? removedRecords.compactMap(\.relativePath) : []
        let lyricPaths = deleteFiles ? removedRecords.compactMap(\.lyricRelativePath) : []
        database.delete(ids: ids, filePaths: paths)
        ids.forEach { lastPersistedAt[$0] = nil; lastPersistedProgress[$0] = nil }
        let staging = ids.map { stagingDirectory.appendingPathComponent("\($0).part") }
        Task {
            for worker in cancelled { await worker.value }
            await removeFiles(paths: paths, lyrics: lyricPaths, staging: staging)
            if !paths.isEmpty { _ = await localMusic.scan() }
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
        database.update(changed)
    }

    private func pumpQueue() {
        accountDidChange()
        guard runningTasks.count < maxConcurrent else { return }
        let candidates = tasks
            .filter { $0.status == .queued && runningTasks[$0.id] == nil }
            .sorted { $0.createdAt < $1.createdAt }
        for task in candidates {
            guard runningTasks.count < maxConcurrent else { break }
            let id = task.id
            let attempt = UUID()
            let worker = Task { [weak self] in
                guard let self else { return }
                await self.execute(taskID: id, attempt: attempt)
                guard self.runningTasks[id]?.attempt == attempt else { return }
                self.runningTasks[id] = nil
                self.pumpQueue()
            }
            runningTasks[id] = Run(attempt: attempt, task: worker, accountGeneration: account.identityGeneration)
        }
    }

    private func isCurrent(_ id: String, attempt: UUID) -> Bool {
        guard let run = runningTasks[id], run.attempt == attempt, run.accountGeneration == account.identityGeneration else { return false }
        return !run.task.isCancelled
    }

    private func verifyRun(_ id: String, attempt: UUID) throws {
        guard isCurrent(id, attempt: attempt) else { throw CancellationError() }
    }

    private func execute(taskID: String, attempt: UUID) async {
        guard isCurrent(taskID, attempt: attempt) else { return }
        guard let initial = tasks.first(where: { $0.id == taskID }), initial.status == .queued else { return }
        var task = initial
        let identity = account.playbackIdentity
        task.status = .preparing
        task.errorMessage = nil
        task.pauseReason = nil
        task.updatedAt = .now
        update(task, forcePersist: true)

        var publication: PublishedDownload?
        do {
            let owner = Self.batchOwner(identity)
            var reprepared = false
            if task.batchID?.isEmpty != false || task.batchOwner.map({ $0 != owner }) == true {
                task = try await prepareTask(task, identity: identity, attempt: attempt)
                reprepared = true
            }

            try verifyRun(taskID, attempt: attempt)
            let stagingName = "\(task.id).part"
            task.stagingFile = stagingName
            let stagingURL = stagingDirectory.appendingPathComponent(stagingName)

            var urlAttempt = 0
            var resolvedLink: SongDownloadResolvedLink?
            while urlAttempt < 2 {
                try verifyRun(taskID, attempt: attempt)
                let link: SongDownloadResolvedLink
                do {
                    link = try await api.resolveLink(task: task, identity: identity)
                } catch SongDownloadError.batchUnavailable where !reprepared {
                    try verifyRun(taskID, attempt: attempt)
                    task = try await prepareTask(task, identity: identity, attempt: attempt)
                    reprepared = true
                    continue
                }
                try verifyRun(taskID, attempt: attempt)
                task.batchOwner = owner
                if task.actualSource != link.actualSource || task.actualSongID != link.actualSongID ||
                    task.actualQualityKey != link.actualQualityKey || task.resourceIdentity != link.resourceIdentity {
                    task.resetResume()
                }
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
                    let transfer = UUID()
                    runningTasks[taskID]?.transfer = transfer
                    let meta = try await DownloadStreamTransfer.download(
                        url: link.url,
                        to: stagingURL,
                        etag: task.resumeETag,
                        lastModified: task.resumeLastModified,
                        expectedTotal: task.resumeTotalBytes
                    ) { [weak self] progress in
                        Task { @MainActor [weak self] in
                            self?.applyProgress(taskID: taskID, attempt: attempt, transfer: transfer, progress: progress)
                        }
                    }
                    try verifyRun(taskID, attempt: attempt)
                    runningTasks[taskID]?.transfer = nil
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
                    try verifyRun(taskID, attempt: attempt)
                    runningTasks[taskID]?.transfer = nil
                    urlAttempt += 1
                    task.resetResume()
                    update(task, forcePersist: true)
                } catch {
                    try verifyRun(taskID, attempt: attempt)
                    runningTasks[taskID]?.transfer = nil
                    if let current = tasks.first(where: { $0.id == taskID }) { task = current }
                    throw error
                }
            }

            guard let resolvedLink else { throw SongDownloadError.invalidPayload }
            try verifyRun(taskID, attempt: attempt)

            task.status = .processing
            task.updatedAt = .now
            update(task, forcePersist: true)

            let finalResult: PublishedDownload
            do {
                finalResult = try await finalizeFile(stagingURL: stagingURL, task: task, link: resolvedLink)
                publication = finalResult
            } catch let error as SongDownloadError {
                if case .unavailable = error {
                    // 错误响应体已删除，复位续传元信息以免下次重试对错误页发起 Range。
                    task.resetResume()
                    task.stagingFile = nil
                }
                throw error
            }
            try verifyRun(taskID, attempt: attempt)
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
            let linkRecord = LocalMusicLinkRecord(
                relativePath: finalResult.relativePath,
                source: task.source.lowercased(),
                songID: task.songID,
                qualityKey: task.effectiveQualityKey,
                qualityLabel: task.effectiveQualityBadge,
                taskID: task.id,
                updatedAt: .now
            )
            try await database.complete(task, link: linkRecord)
            try verifyRun(taskID, attempt: attempt)
            publication = nil
            if let index = tasks.firstIndex(where: { $0.id == taskID }) { tasks[index] = task }
            _ = await localMusic.scan()
        } catch {
            if let publication {
                database.deleteLinks(relativePaths: [publication.relativePath])
                await removeFiles(paths: [publication.relativePath], lyrics: [publication.lyricRelativePath].compactMap { $0 })
                task.relativePath = nil
                task.lyricRelativePath = nil
                task.fileSize = nil
                task.resetResume()
            }
            guard isCurrent(taskID, attempt: attempt) else { return }
            task.updatedAt = .now
            if case .quotaExceeded(let quota, let reason) = error as? SongDownloadError {
                task.status = .paused
                task.pauseReason = reason == "DAILY_DOWNLOAD_LIMIT_EXCEEDED" ? "已达单日下载上限" : "下载配额不足"
                update(task, forcePersist: true)
                pauseQueuedForQuota(reason: reason)
                quotaAlert = .make(quota: quota, reason: reason)
            } else {
                if case .retryableLink = error as? DownloadTransferError { task.resetResume() }
                task.status = .failed
                task.errorMessage = (error is CancellationError) ? "下载已中断，请重试" : DownloadTransferError.localizedMessage(for: error)
                update(task, forcePersist: true)
            }
        }
    }

    private func prepareTask(_ record: DownloadTaskRecord, identity: PlaybackIdentity, attempt: UUID) async throws -> DownloadTaskRecord {
        let batch = UUID().uuidString.lowercased()
        let version = (bootstrapStore.configuration?.downloadProtocolVersion ?? record.protocolVersion) == 3 ? 3 : 2
        let item = SongDownloadPrepareItem(taskId: record.id, source: record.source, songId: record.songID,
            name: record.title, singer: record.artist, album: record.album, cover: record.coverURL,
            durationMs: Self.durationMillis(record.duration), qualityKey: record.qualityKey, extra: record.extra)
        let result = try await api.prepare(batchID: batch, items: [item], protocolVersion: version, identity: identity)
        try verifyRun(record.id, attempt: attempt)
        guard result.allowed else { throw SongDownloadError.quotaExceeded(result.quota, reason: result.reason) }
        var task = record
        task.batchID = result.batchId ?? batch
        task.protocolVersion = version
        task.batchOwner = Self.batchOwner(identity)
        update(task, forcePersist: true)
        return task
    }

    private func applyProgress(taskID: String, attempt: UUID, transfer: UUID, progress: DownloadTransferProgress) {
        guard isCurrent(taskID, attempt: attempt), runningTasks[taskID]?.transfer == transfer,
              let index = tasks.firstIndex(where: { $0.id == taskID }),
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

    private func finalizeFile(stagingURL: URL, task: DownloadTaskRecord, link: SongDownloadResolvedLink) async throws -> PublishedDownload {
        var sidecar: String?
        if PreferenceStore.shared.value(PreferenceKeys.downloadLyrics),
           let document = try? await lyrics.lyrics(for: task.toTrackSummary) {
            sidecar = DownloadAudioSniffer.renderLRC(from: document)
        }
        try Task.checkCancellation()
        return try await files.publish(staging: stagingURL, directory: downloadsDirectory,
                                       root: LocalMediaPaths.documents, task: task,
                                       extensionHint: link.fileExtension, lyrics: sidecar)
    }

    private func removeFiles(paths: [String], lyrics: [String], staging: [URL] = []) async {
        let root = LocalMediaPaths.documents
        let audio = paths.compactMap { LocalMediaPaths.file($0, under: root) }
        let sidecars = lyrics.compactMap { LocalMediaPaths.file($0, under: root) }
        await files.remove(audio: audio, lyrics: sidecars, staging: staging)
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
            database.update([record])
        }
    }
}

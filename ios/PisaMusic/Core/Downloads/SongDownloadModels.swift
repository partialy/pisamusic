import Foundation

nonisolated enum DownloadTaskStatus: String, Codable, Sendable {
    case queued
    case preparing
    case downloading
    case processing
    case completed
    case paused
    case failed
    case cancelled

    var isTerminal: Bool {
        self == .completed || self == .failed || self == .cancelled
    }

    var isActive: Bool {
        self == .queued || self == .preparing || self == .downloading || self == .processing
    }

    var canPause: Bool {
        self == .queued || self == .preparing || self == .downloading
    }

    var canResume: Bool {
        self == .paused
    }

    var displayTitle: String {
        switch self {
        case .queued: "等待中"
        case .preparing: "准备中"
        case .downloading: "下载中"
        case .processing: "写入中"
        case .completed: "已完成"
        case .paused: "已暂停"
        case .failed: "下载失败"
        case .cancelled: "已取消"
        }
    }
}

nonisolated struct DownloadTaskRecord: Identifiable, Hashable, Codable, Sendable {
    let id: String
    let environment: String
    let source: String
    let songID: String
    let title: String
    let artist: String
    let album: String
    var coverURL: String?
    var duration: Double
    var qualityKey: String
    var qualityLabel: String?
    var extra: [String: String]?
    var status: DownloadTaskStatus
    var progress: Double
    var downloadedBytes: Int64
    var totalBytes: Int64
    var errorMessage: String?
    var pauseReason: String?
    var batchID: String?
    var protocolVersion: Int
    var actualSource: String?
    var actualSongID: String?
    var actualQualityKey: String?
    var resourceIdentity: String?
    var downgraded: Bool
    var resumeETag: String?
    var resumeLastModified: String?
    var resumeTotalBytes: Int64?
    var stagingFile: String?
    var relativePath: String?
    var lyricRelativePath: String?
    var fileSize: Int64?
    var createdAt: Date
    var updatedAt: Date
    var completedAt: Date?
    var batchOwner: String? = nil

    var effectiveQualityKey: String { actualQualityKey ?? qualityKey }
    var effectiveQualityBadge: String {
        PlaybackQualityRouter.badge(effectiveQualityKey, label: qualityLabel)
    }

    var fileURL: URL? {
        relativePath.flatMap { LocalMediaPaths.file($0, under: LocalMediaPaths.documents) }
    }

    var lyricURL: URL? {
        lyricRelativePath.flatMap { LocalMediaPaths.file($0, under: LocalMediaPaths.documents) }
    }

    mutating func resetResume() {
        downloadedBytes = 0
        totalBytes = 0
        progress = 0
        resumeETag = nil
        resumeLastModified = nil
        resumeTotalBytes = nil
    }

    var toTrackSummary: TrackSummary {
        // 保留在线身份（syncSource + syncID），确保已下载歌曲仍支持云端收藏和加入云端歌单；
        // 播放使用任务 ID 定位对应的完成记录，收藏和同步保留原音源身份。
        var track = TrackSummary.catalogTrack(
            source: source,
            id: songID,
            name: title,
            singer: artist,
            album: album,
            cover: coverURL,
            duration: duration,
            extra: extra,
            playable: true,
            downloadTaskID: status == .completed ? id : nil
        )
        track.qualityLabel = effectiveQualityBadge
        return track
    }
}

nonisolated struct LocalMusicLinkRecord: Sendable, Equatable {
    let relativePath: String
    let source: String
    let songID: String
    let qualityKey: String?
    let qualityLabel: String?
    let taskID: String?
    let updatedAt: Date

    var fileURL: URL? {
        LocalMediaPaths.file(relativePath, under: LocalMediaPaths.documents)
    }
}

// MARK: - 服务端下载配额与协议模型

nonisolated struct SongDownloadQuotaDimension: Decodable, Equatable, Sendable {
    let limit: Int64?
    let used: Int64
    let remaining: Int64?
}

nonisolated struct SongDownloadDeviceQuota: Decodable, Equatable, Sendable {
    let daily: SongDownloadQuotaDimension?
    let weekly: SongDownloadQuotaDimension?
    let monthly: SongDownloadQuotaDimension?
    let total: SongDownloadQuotaDimension?
    let dailyHardLimit: SongDownloadQuotaDimension?
}

nonisolated struct SongDownloadQuotaSnapshot: Decodable, Equatable, Sendable {
    let subjectType: String
    let subjectKey: String
    let isGuest: Bool
    let overrideEnabled: Bool
    let tierSource: String?
    let extraRemaining: Int64
    let dailyHardLimit: SongDownloadQuotaDimension?
    let daily: SongDownloadQuotaDimension
    let weekly: SongDownloadQuotaDimension
    let monthly: SongDownloadQuotaDimension
    let total: SongDownloadQuotaDimension
    let deviceQuota: SongDownloadDeviceQuota?
    let reason: String?

    enum CodingKeys: String, CodingKey {
        case subjectType, subjectKey, isGuest, overrideEnabled, tierSource, extraRemaining
        case dailyHardLimit, daily, weekly, monthly, total, deviceQuota, reason
    }

    init(
        subjectType: String,
        subjectKey: String,
        isGuest: Bool,
        overrideEnabled: Bool,
        tierSource: String?,
        extraRemaining: Int64,
        dailyHardLimit: SongDownloadQuotaDimension?,
        daily: SongDownloadQuotaDimension,
        weekly: SongDownloadQuotaDimension,
        monthly: SongDownloadQuotaDimension,
        total: SongDownloadQuotaDimension,
        deviceQuota: SongDownloadDeviceQuota?,
        reason: String? = nil
    ) {
        self.subjectType = subjectType
        self.subjectKey = subjectKey
        self.isGuest = isGuest
        self.overrideEnabled = overrideEnabled
        self.tierSource = tierSource
        self.extraRemaining = extraRemaining
        self.dailyHardLimit = dailyHardLimit
        self.daily = daily
        self.weekly = weekly
        self.monthly = monthly
        self.total = total
        self.deviceQuota = deviceQuota
        self.reason = reason
    }
}

nonisolated struct SongDownloadPrepareItem: Encodable, Sendable {
    let taskId: String
    let source: String
    let songId: String
    let name: String
    let singer: String
    let album: String
    let cover: String?
    let durationMs: Int64?
    let qualityKey: String
    let extra: [String: String]?
}

nonisolated struct SongDownloadPrepareRequest: Encodable, Sendable {
    let clientBatchId: String
    let platform: String
    let supportsKgLiteFallback: Bool?
    let items: [SongDownloadPrepareItem]
}

nonisolated struct SongDownloadPrepareResponse: Decodable, Sendable {
    let allowed: Bool
    let deduplicated: Bool?
    let batchId: String?
    let chargedCount: Int?
    let requiredCount: Int?
    let reason: String?
    let quota: SongDownloadQuotaSnapshot
}

nonisolated struct SongDownloadLinkRequest: Encodable, Sendable {
    let clientBatchId: String
    let taskId: String
}

nonisolated struct SongDownloadV3LinkData: Decodable, Sendable {
    let originSource: String
    let originSongId: String
    let requestedQualityKey: String
    let actualSource: String
    let actualSongId: String
    let actualQualityKey: String
    let resourceIdentity: String
    let `extension`: String?
    let switched: Bool?
    let downgraded: Bool?
    let url: String
}

nonisolated struct SongDownloadResolvedLink: Sendable {
    let url: URL
    let actualSource: String
    let actualSongID: String
    let actualQualityKey: String
    let resourceIdentity: String?
    let fileExtension: String?
    let downgraded: Bool
}

nonisolated enum SongDownloadError: LocalizedError, Sendable {
    case quotaExceeded(SongDownloadQuotaSnapshot, reason: String?)
    case permissionDenied(String)
    case deviceReviewRequired(String)
    case unavailable(String)
    case invalidPayload
    case batchUnavailable
    case cancelled

    var errorDescription: String? {
        switch self {
        case .quotaExceeded(_, let reason):
            reason == "DAILY_DOWNLOAD_LIMIT_EXCEEDED" ? "今日下载次数已达上限，请明日再试" : "下载配额不足"
        case .permissionDenied(let msg): msg
        case .deviceReviewRequired(let msg): msg
        case .unavailable(let msg): msg
        case .invalidPayload: "下载链接响应无效"
        case .batchUnavailable: "下载批次已失效，请重试"
        case .cancelled: "已取消下载"
        }
    }
}

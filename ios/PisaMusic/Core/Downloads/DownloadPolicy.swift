import Foundation

/// 对齐 Android `BatchDownloadPolicy`、`SongOnlineAction` 与 `SongDownloadQuotaDialog`。
nonisolated enum BatchDownloadPolicy {
    static let defaultStandardMax = 10
    static let defaultVip1Max = 100
    static let largeBatchConfirmThreshold = 100

    static func maxCount(
        bootstrap: GatewayBootstrap?,
        isLoggedIn: Bool,
        isValidVIP: Bool,
        vipLevel: Int?
    ) -> Int? {
        guard isLoggedIn else { return nil }
        let policy = bootstrap?.batchDownload
        let standard = clamp(policy?.standardMax ?? defaultStandardMax)
        guard isValidVIP else { return standard }
        let level = max(1, vipLevel ?? 1)
        let vipMap = (policy?.vipLevelMax ?? [:]).compactMap { key, value -> (Int, Int)? in
            guard let parsed = Int(key), parsed > 0 else { return nil }
            return (parsed, clamp(value))
        }
        if let exact = vipMap.first(where: { $0.0 == level })?.1 { return exact }
        if let lower = vipMap.filter({ $0.0 <= level }).max(by: { $0.0 < $1.0 })?.1 { return lower }
        if let vip1 = vipMap.first(where: { $0.0 == 1 })?.1 { return vip1 }
        return defaultVip1Max
    }

    static func limitExceededMessage(_ limit: Int) -> String {
        "为防止触发接口限流，单次下载最多\(limit)首！"
    }

    static func largeBatchConfirmMessage(_ count: Int) -> String {
        "即将添加 \(count) 首歌曲到下载队列，是否继续？"
    }

    static let loginRequiredMessage = "该功能需登录使用"

    private static func clamp(_ value: Int) -> Int {
        min(5000, max(1, value))
    }
}

nonisolated enum SongDownloadPrecheck {
    /// 返回 nil 表示允许进入下载流程；返回文案时按 Android 规则提示并阻断。
    static func blockedMessage(for track: TrackSummary, bootstrap: GatewayBootstrap?) -> String? {
        if track.isLocalMusic { return "本地歌曲不支持在线下载" }
        guard let source = track.syncSource, let id = track.syncID, !id.isEmpty else {
            return "当前音源暂不支持此操作"
        }
        if source == "cloud" && track.playable == false {
            return "该云盘歌曲已禁用，暂不可下载"
        }
        if let bootstrap {
            if bootstrap.userPermissions?.downloadEnabled == false {
                return "当前音源暂不支持此操作"
            }
            if !bootstrap.supports(source: source, capability: "download") {
                return "当前音源暂不支持此操作"
            }
        }
        return nil
    }
}

/// 配额不足弹窗的逐字中文文案模型（严格对齐 Android `SongDownloadQuotaDialog`）。
nonisolated struct SongDownloadQuotaPresentation: Identifiable, Equatable, Sendable {
    let id = UUID()
    let title: String
    let message: String
    let isGuest: Bool
    let isDailyHardLimit: Bool
    let showsRedeem: Bool
    let showsLogin: Bool
    let confirmTitle: String

    static func make(quota: SongDownloadQuotaSnapshot, reason: String?) -> Self {
        let isGuest = quota.isGuest || quota.subjectType == "device"
        let effectiveReason = reason ?? quota.reason
        if effectiveReason == "DAILY_DOWNLOAD_LIMIT_EXCEEDED" {
            let candidates = [quota.dailyHardLimit, quota.deviceQuota?.dailyHardLimit].compactMap { $0 }.filter { $0.limit != nil }
            let hard = candidates.min(by: { ($0.remaining ?? 0) < ($1.remaining ?? 0) })
            let lines: [String]
            if let hard, let limit = hard.limit {
                lines = [
                    "本次下载超过单日上限。",
                    "今日已下载：\(hard.used) / \(limit) 首",
                    "今日剩余：\(hard.remaining ?? 0) 首（北京时间0点刷新）",
                    "剩余下载次数不受影响。"
                ]
            } else {
                lines = ["今日下载次数已达上限，请明日再试"]
            }
            return Self(
                title: isGuest ? "下载配额不足" : "单日下载上限",
                message: lines.joined(separator: "\n"),
                isGuest: isGuest,
                isDailyHardLimit: true,
                showsRedeem: isGuest,
                showsLogin: isGuest,
                confirmTitle: "我知道了"
            )
        }

        var lines = ["下载配额不足，当前剩余："]
        if let hard = quota.dailyHardLimit, let limit = hard.limit {
            lines.append("单日下载剩余：\(hard.remaining ?? 0) / \(limit) 首（北京时间0点刷新）")
        }
        if let limit = quota.daily.limit {
            lines.append("\(quota.daily.remaining ?? 0) / \(limit)（次/天，0点刷新）")
        }
        if let limit = quota.weekly.limit {
            lines.append("\(quota.weekly.remaining ?? 0) / \(limit)（次/周，周一0点刷新）")
        }
        if let limit = quota.monthly.limit {
            lines.append("\(quota.monthly.remaining ?? 0) / \(limit)（次/月，1号0点刷新）")
        }
        if let limit = quota.total.limit {
            lines.append("\(quota.total.remaining ?? 0) / \(limit)（总数）")
        }
        if let device = quota.deviceQuota {
            if let dim = device.daily, let limit = dim.limit {
                lines.append("设备常规剩余：\(dim.remaining ?? 0) / \(limit)（次/天，0点刷新）")
            }
            if let dim = device.weekly, let limit = dim.limit {
                lines.append("设备常规剩余：\(dim.remaining ?? 0) / \(limit)（次/周，周一0点刷新）")
            }
            if let dim = device.monthly, let limit = dim.limit {
                lines.append("设备常规剩余：\(dim.remaining ?? 0) / \(limit)（次/月，1号0点刷新）")
            }
            if let dim = device.total, let limit = dim.limit {
                lines.append("设备常规剩余：\(dim.remaining ?? 0) / \(limit)（总数）")
            }
        }
        if quota.extraRemaining > 0 {
            lines.append("额外可用次数：\(quota.extraRemaining) 次（常规配额不足时优先自动抵扣）")
        }
        if isGuest {
            lines.append("")
            lines.append("当前为游客模式，登录账号即可获取更高下载配额及注册赠送次数。")
        }
        return Self(
            title: "下载配额不足",
            message: lines.joined(separator: "\n"),
            isGuest: isGuest,
            isDailyHardLimit: false,
            showsRedeem: true,
            showsLogin: isGuest,
            confirmTitle: "我知道了"
        )
    }

    static func info(quota: SongDownloadQuotaSnapshot) -> Self {
        let isGuest = quota.isGuest || quota.subjectType == "device"
        var lines: [String] = []
        if let hard = quota.dailyHardLimit, let limit = hard.limit {
            lines.append("单日硬上限：剩余 \(hard.remaining ?? 0) / \(limit) 首（0点刷新）")
        }
        lines.append(formatDim("日配额", quota.daily))
        lines.append(formatDim("周配额", quota.weekly))
        lines.append(formatDim("月配额", quota.monthly))
        lines.append(formatDim("总配额", quota.total))
        if let device = quota.deviceQuota {
            if let hard = device.dailyHardLimit, let limit = hard.limit {
                lines.append("设备单日上限：剩余 \(hard.remaining ?? 0) / \(limit) 首")
            }
            if let dim = device.daily, dim.limit != nil { lines.append(formatDim("设备日配额", dim)) }
            if let dim = device.weekly, dim.limit != nil { lines.append(formatDim("设备周配额", dim)) }
            if let dim = device.monthly, dim.limit != nil { lines.append(formatDim("设备月配额", dim)) }
            if let dim = device.total, dim.limit != nil { lines.append(formatDim("设备总配额", dim)) }
        }
        lines.append("额外可用次数：\(quota.extraRemaining) 次")
        if isGuest {
            lines.append("")
            lines.append("当前为游客模式，登录账号即可获取更高下载配额及注册赠送次数。")
        }
        return Self(
            title: "下载配额",
            message: lines.joined(separator: "\n"),
            isGuest: isGuest,
            isDailyHardLimit: false,
            showsRedeem: true,
            showsLogin: isGuest,
            confirmTitle: "我知道了"
        )
    }

    private static func formatDim(_ label: String, _ dim: SongDownloadQuotaDimension) -> String {
        guard let limit = dim.limit else { return "\(label)：不限（已用 \(dim.used)）" }
        return "\(label)：剩余 \(dim.remaining ?? 0) / \(limit)"
    }
}

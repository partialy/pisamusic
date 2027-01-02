import Foundation

/// 播放模式。
nonisolated enum PlayMode: String, CaseIterable, Identifiable, Codable, Sendable {
    case order
    case shuffle
    case single

    var id: Self { self }

    var title: String {
        switch self {
        case .order: "列表循环"
        case .shuffle: "随机播放"
        case .single: "单曲循环"
        }
    }

    var symbol: String {
        switch self {
        case .order: "repeat"
        case .shuffle: "shuffle"
        case .single: "repeat.1"
        }
    }

    func next() -> PlayMode {
        switch self {
        case .order: .shuffle
        case .shuffle: .single
        case .single: .order
        }
    }
}

/// 默认音质偏好，实际单曲档位来自音源配置和查询结果。
enum AudioQualityOption: String, CaseIterable, Identifiable {
    case standard
    case high
    case lossless
    case hiRes

    var id: Self { self }

    var title: String {
        switch self {
        case .standard: "标准音质"
        case .high: "极高音质"
        case .lossless: "SQ 无损"
        case .hiRes: "Hi-Res"
        }
    }

    var badgeText: String {
        switch self {
        case .standard: "标准"
        case .high: "极高"
        case .lossless: "SQ 无损"
        case .hiRes: "Hi-Res"
        }
    }

    var detail: String {
        switch self {
        case .standard: "128 kbps · 省流量"
        case .high: "320 kbps · 均衡清晰"
        case .lossless: "FLAC · CD 级无损"
        case .hiRes: "24bit / 96kHz · 母带解析"
        }
    }
}

/// 播放倍速与升降调参数。
struct PlaybackTuning: Codable, Equatable {
    var speed: Double = 1.0
    var pitchSemitones: Int = 0

    var isDefault: Bool {
        abs(speed - 1.0) < 0.01 && pitchSemitones == 0
    }

    var badgeText: String? {
        var parts: [String] = []
        if abs(speed - 1.0) >= 0.01 {
            parts.append(String(format: "%.1fx", speed))
        }
        if pitchSemitones > 0 {
            parts.append("升\(pitchSemitones)调")
        } else if pitchSemitones < 0 {
            parts.append("降\(-pitchSemitones)调")
        }
        return parts.isEmpty ? nil : parts.joined(separator: " | ")
    }
}

/// 流光封面背景调参。
struct FlowBackgroundConfig: Codable, Equatable {
    var glowIntensity: Double = 0.65
    var motionAmplitude: Double = 0.55
    var speedMultiplier: Double = 1.0
}

/// 切歌方向（驱动标题滚筒交接动效）。
enum TrackSwitchDirection: Equatable {
    case next
    case previous
    case direct
}

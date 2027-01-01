import Foundation

/// 音源协议键与界面完整、短标签分离，遵循 agents/CROSS_MODULE.md。
nonisolated enum MusicSource: String, Codable, CaseIterable {
    case kg, wy, qq, kw, soda, migu, qianqian, fivesing, bilibili, apple, jamendo, joox, cloud, local
    case kgLite = "kg-lite"

    var fullLabel: String {
        switch self {
        case .kg: "KG"
        case .wy: "WY"
        case .qq: "QQ"
        case .kgLite: "KL"
        case .kw: "KW"
        case .qianqian: "QI"
        case .apple: "AP"
        case .bilibili: "BL"
        case .fivesing: "5S"
        case .soda: "SD"
        case .migu: "MG"
        case .jamendo: "JM"
        case .joox: "JX"
        case .cloud: "云盘"
        case .local: "本地"
        }
    }

    var shortLabel: String {
        switch self {
        case .kg: "K"
        case .wy: "Y"
        case .qq: "Q"
        case .kgLite, .local: "L"
        case .kw: "W"
        case .apple: "A"
        case .bilibili: "B"
        case .fivesing: "5"
        case .soda: "S"
        case .migu: "M"
        case .cloud: "C"
        case .qianqian, .jamendo, .joox: fullLabel
        }
    }

    static func shortLabel(for display: String) -> String {
        let raw = display.trimmingCharacters(in: .whitespacesAndNewlines)
        if let source = Self(rawValue: raw.lowercased()) { return source.shortLabel }
        return allCases.first { $0.fullLabel == raw.uppercased() }?.shortLabel ?? raw
    }

    /// 兼容列表模拟数据、旧短标和完整标签；真实曲目优先使用 syncSource。
    static func badgeSource(for display: String) -> Self? {
        let value = display.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
        switch value {
        case "L": return .local
        case "WN": return .kw
        case "KC": return .kg
        case "YC": return .wy
        case "千": return .qianqian
        case "J": return .jamendo
        default:
            return Self(rawValue: value.lowercased()) ??
                allCases.first { $0.fullLabel == value || $0.shortLabel == value }
        }
    }

    func playbackFields(_ values: [String: String]?) -> [String: String]? {
        let allowed: Set<String>
        switch self {
        case .kgLite: allowed = ["album_id", "album_audio_id"]
        case .migu: allowed = ["content_id", "resource_type", "format_type", "copyright_id", "song_id", "album_id"]
        case .qq: allowed = ["songmid", "song_id", "media_mid", "song_type", "album_mid"]
        default: return nil
        }
        let filtered = (values ?? [:]).filter { allowed.contains($0.key) && $0.value.range(of: "^[A-Za-z0-9_-]{1,191}$", options: .regularExpression) != nil }
        return filtered.isEmpty ? nil : filtered
    }
}

import Foundation

/// 音源协议键与界面完整、短标签分离，遵循 agents/SOURCE_BADGES.md。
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
        case .qianqian: "QIAN"
        case .apple: "AP"
        case .bilibili: "BL"
        case .fivesing: "5S"
        case .soda: "SD"
        case .migu: "MG"
        case .jamendo: "JM"
        case .joox: "JX"
        case .cloud: "C"
        case .local: "L"
        }
    }

    var shortLabel: String {
        switch self {
        case .kg: "K"
        case .wy: "Y"
        case .qq: "Q"
        case .kgLite: "KL"
        case .local: "L"
        case .kw: "W"
        case .apple: "A"
        case .bilibili: "B"
        case .fivesing: "5"
        case .soda: "S"
        case .migu: "M"
        case .cloud: "C"
        case .qianqian: "QI"
        case .jamendo, .joox: fullLabel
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

/// 搜索线路和个人云盘复用音源配色，保留 Android 对应的专用字母标签。
nonisolated enum MusicSourceBadgeIdentity: Equatable {
    case platform(MusicSource)
    case kuwoMusicService
    case kugouCloud
    case neteaseCloud

    var source: MusicSource {
        switch self {
        case .platform(let source): source
        case .kuwoMusicService: .kw
        case .kugouCloud: .kg
        case .neteaseCloud: .wy
        }
    }

    func label(compact: Bool) -> String {
        switch self {
        case .platform(let source): compact ? source.shortLabel : source.fullLabel
        case .kuwoMusicService: "WN"
        case .kugouCloud: "KC"
        case .neteaseCloud: "YC"
        }
    }

    init?(serviceKey: String?, legacyTag: String?) {
        let legacy = Self.resolve(legacyTag)
        if let key = serviceKey?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(),
           let source = MusicSource(rawValue: key) {
            if let legacy, legacy.source == source {
                self = legacy
            } else {
                self = .platform(source)
            }
        } else if let legacy {
            self = legacy
        } else {
            return nil
        }
    }

    private static func resolve(_ legacyTag: String?) -> Self? {
        guard let tag = legacyTag?.trimmingCharacters(in: .whitespacesAndNewlines).uppercased(),
              !tag.isEmpty else { return nil }
        switch tag {
        case "WN": return .kuwoMusicService
        case "KC": return .kugouCloud
        case "YC": return .neteaseCloud
        case "云盘": return .platform(.cloud)
        case "本地": return .platform(.local)
        case "千", "千千", "千千音乐": return .platform(.qianqian)
        case "J": return .platform(.jamendo)
        default:
            let source = MusicSource(rawValue: tag.lowercased())
                ?? MusicSource.allCases.first { $0.fullLabel == tag || $0.shortLabel == tag }
            return source.map(Self.platform)
        }
    }
}

import Foundation

/// 搜索音源选项，与协议音源和 UI 标签分离。
enum MusicSearchSource: String, CaseIterable, Identifiable {
    case kugou = "酷狗音乐"
    case netease = "网易云音乐"
    case kuwo = "酷我（旧搜索）"
    case kuwoMusicService = "酷我（新搜索）"
    case qq = "QQ 音乐"
    case kugouLite = "酷狗概念版"
    case soda = "汽水音乐"
    case migu = "咪咕音乐"
    case qianqian = "千千音乐"
    case fivesing = "5sing"
    case bilibili = "哔哩哔哩"
    case apple = "Apple Music（试听）"
    case jamendo = "Jamendo"
    case joox = "JOOX"

    var id: Self { self }

    var sourceBadge: MusicSourceBadgeIdentity {
        switch self {
        case .kugou: .platform(.kg)
        case .netease: .platform(.wy)
        case .kuwo: .platform(.kw)
        case .kuwoMusicService: .kuwoMusicService
        case .qq: .platform(.qq)
        case .kugouLite: .platform(.kgLite)
        case .soda: .platform(.soda)
        case .migu: .platform(.migu)
        case .qianqian: .platform(.qianqian)
        case .fivesing: .platform(.fivesing)
        case .bilibili: .platform(.bilibili)
        case .apple: .platform(.apple)
        case .jamendo: .platform(.jamendo)
        case .joox: .platform(.joox)
        }
    }

    var service: MusicSource { sourceBadge.source }

    var supportsPlaylists: Bool {
        [.kugou, .netease, .kuwoMusicService, .qq, .soda, .migu, .bilibili, .apple].contains(self)
    }

    var supportsArtists: Bool {
        self == .kugou || self == .netease || self == .qq
    }
}

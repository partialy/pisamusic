import Foundation

/// 搜索音源选项。第一版只由本地模拟目录消费。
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

    var badge: String {
        switch self {
        case .kugou: "K"
        case .netease: "Y"
        case .kuwo: "W"
        case .kuwoMusicService: "WN"
        case .qq: "Q"
        case .kugouLite: "KL"
        case .soda: "S"
        case .migu: "M"
        case .qianqian: "千"
        case .fivesing: "5"
        case .bilibili: "B"
        case .apple: "A"
        case .jamendo: "J"
        case .joox: "JX"
        }
    }

    var supportsArtists: Bool {
        self == .kugou || self == .netease || self == .qq
    }
}

enum AppRoute: Hashable {
    case collection(MusicCollectionSummary)
    case search(initialQuery: String? = nil)
    case dailyRecommendation
    case roaming
    case musicSpace
    case cloudMusicBrowse
    case cloudMusicSubmit
    case cloudMusicHistory
    case radarPlaylist
    case radio
    case cloud
    case playlistSquare
    case listenTogether
    case checkIn
    case faq
    case account
    case login
    case accountFeature(AccountFeature)
    case favorites
    case thirdPartyFavorites(ThirdPartyProvider)
    case playlists
    case favoriteArtists
    case localMusic
    case localMusicGroup(LocalMusicGroupKey)
    case downloads
    case history
    case notifications
    case settings
    case sidebarFeature(RootSidebarFeature)

    var title: String {
        switch self {
        case .collection(let summary): summary.title
        case .search: "搜索"
        case .dailyRecommendation: "每日推荐"
        case .roaming: "随听空间"
        case .musicSpace: "音乐空间"
        case .cloudMusicBrowse: "搜索云盘"
        case .cloudMusicSubmit: "我要投稿"
        case .cloudMusicHistory: "投稿记录"
        case .radarPlaylist: "雷达歌单"
        case .radio: "FM"
        case .cloud: "云盘"
        case .playlistSquare: "歌单广场"
        case .listenTogether: "一起听"
        case .checkIn: "签到"
        case .faq: "常见问题"
        case .account: "我的资料"
        case .login: "登录"
        case .accountFeature(let feature): feature.title
        case .favorites: "收藏曲目"
        case .thirdPartyFavorites(let provider): "\(provider.title)收藏"
        case .playlists: "我的歌单"
        case .favoriteArtists: "歌手收藏"
        case .localMusic: "本地音乐"
        case .localMusicGroup(let key): key.title
        case .downloads: "下载管理"
        case .history: "听歌足迹"
        case .notifications: "通知"
        case .settings: "设置"
        case .sidebarFeature(let feature): feature.title
        }
    }

    var symbol: String {
        switch self {
        case .collection: "music.note.list"
        case .search: "magnifyingglass"
        case .dailyRecommendation: "calendar"
        case .roaming: "record.circle"
        case .musicSpace: "icloud.fill"
        case .cloudMusicBrowse: "magnifyingglass"
        case .cloudMusicSubmit: "icloud.and.arrow.up"
        case .cloudMusicHistory: "clock.arrow.circlepath"
        case .radarPlaylist: "dot.radiowaves.left.and.right"
        case .radio: "radio"
        case .cloud: "icloud"
        case .playlistSquare: "square.grid.2x2"
        case .listenTogether: "person.2"
        case .checkIn: "checkmark.seal"
        case .faq: "questionmark.circle"
        case .account: "person.crop.circle"
        case .login: "person.crop.circle"
        case .accountFeature(let feature): feature.symbol
        case .favorites, .thirdPartyFavorites: "heart.fill"
        case .playlists: "music.note.list.star"
        case .favoriteArtists: "person"
        case .localMusic, .localMusicGroup: "music.note"
        case .downloads: "arrow.down.circle"
        case .history: "clock.arrow.circlepath"
        case .notifications: "bell"
        case .settings: "gearshape"
        case .sidebarFeature(let feature): feature.symbol
        }
    }

    var collectionReference: MusicCollectionReference? {
        switch self {
        case .collection(let summary): summary.reference
        case .dailyRecommendation: .daily
        case .radarPlaylist: .radar
        case .favorites: .favorites
        case .thirdPartyFavorites(let provider): .thirdPartyFavorites(provider)
        case .downloads: .downloads
        case .history: .history
        default: nil
        }
    }

    /// 账号、设置、联系作者与专用搜索入口保留各自的展示方式。
    var usesDetailDrawer: Bool {
        switch self {
        case .search, .settings, .account, .login, .accountFeature, .sidebarFeature(.contactAuthor): false
        default: true
        }
    }
}

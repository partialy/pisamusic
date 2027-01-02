extension AppRoute {
    var tone: FeatureTone {
        switch self {
        case .favorites, .thirdPartyFavorites, .dailyRecommendation, .listenTogether: .rose
        case .search, .musicSpace, .cloud, .cloudMusicBrowse, .cloudMusicSubmit, .cloudMusicHistory,
             .localMusic, .localMusicGroup, .account, .login, .accountFeature, .notifications, .sidebarFeature: .sky
        case .collection, .radarPlaylist, .playlistSquare, .radio, .history, .favoriteArtists: .violet
        case .downloads, .roaming: .emerald
        case .playlists, .checkIn, .faq, .settings: .amber
        }
    }

    var subtitle: String {
        switch self {
        case .collection(let summary): summary.subtitle
        case .search: "搜索歌曲与歌单"
        case .dailyRecommendation: "专属每日好歌"
        case .roaming: "挑一张唱片"
        case .musicSpace: "宝藏歌曲共享"
        case .radarPlaylist: "同频好歌探索"
        case .radio: "发现喜欢的声音"
        case .cloud: "云端音乐收藏"
        case .cloudMusicBrowse: "搜索共享曲库"
        case .cloudMusicSubmit: "分享音乐"
        case .cloudMusicHistory: "查看投稿进度"
        case .playlistSquare: "发现更多歌单"
        case .listenTogether: "和朋友分享音乐"
        case .checkIn: "每日签到"
        case .faq: "使用帮助"
        case .account: "登录后同步音乐"
        case .login: "登录账号"
        case .accountFeature(let feature): feature.title
        case .favorites: "我的红心收藏"
        case .thirdPartyFavorites(let provider): "\(provider.title)红心收藏"
        case .playlists: "自建与收藏"
        case .favoriteArtists: "收藏的歌手"
        case .localMusic, .localMusicGroup: "设备内音乐"
        case .downloads: "离线播放"
        case .history: "回味听过的歌"
        case .notifications: "站内消息"
        case .settings: "应用与外观"
        case .sidebarFeature(let feature): feature.title
        }
    }
}

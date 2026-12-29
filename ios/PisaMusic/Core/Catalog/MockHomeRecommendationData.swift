import Foundation

/// 首页推荐验收用的额外目录；原有个人歌单仍由模拟曲库单独提供。
enum MockHomeRecommendationData {
    static let tracks: [TrackSummary] = [
        track("mock-09", "远山的回声", "山间电台", "山野来信", "DefaultTrackCover", 208),
        track("mock-10", "窗外的雨", "白昼邮局", "雨天信箱", "HomeRadarFeature", 234, quality: "Hi-Res"),
        track("mock-11", "海边的下午", "橘子海岸", "夏日片段", "HomeCloudFeature", 192),
        track("mock-12", "不赶时间", "林间微风", "慢慢走", "FavoritesCover", 221),
        track("mock-13", "一封未寄出的信", "北岛来信", "遥远的你", "DefaultPlaylistCover", 246),
        track("mock-14", "路灯下的影子", "城市留声", "城市微光", "MineHeader", 214),
        track("mock-15", "青色山丘", "白昼邮局", "山野来信", "DefaultTrackCover", 205, source: "云盘"),
        track("mock-16", "星河缓缓流过", "北岛来信", "夜空序曲", "FavoritesCover", 259, quality: "Hi-Res"),
        track("mock-17", "雨后的街角", "城市留声", "雨天信箱", "HomeRadarFeature", 199),
        track("mock-18", "公路与咖啡", "橘子海岸", "周末漫游", "HomeCloudFeature", 188),
        track("mock-19", "风吹过旧照片", "林间微风", "旧日手记", "DefaultPlaylistCover", 232),
        track("mock-20", "凌晨两点半", "城市留声", "城市微光", "MineHeader", 242, quality: "极高"),
        track("mock-21", "森林里的光", "山间电台", "山野来信", "DailyMint", 213),
        track("mock-22", "梦里的小船", "白昼邮局", "漂流日记", "HomeRadarFeature", 225),
        track("mock-23", "橙色海岸线", "橘子海岸", "夏日片段", "FavoritesCover", 196),
        track("mock-24", "月亮写的诗", "北岛来信", "夜空序曲", "MineHeader", 267, quality: "Hi-Res"),
        track("mock-25", "把烦恼交给风", "林间微风", "慢慢走", "DefaultTrackCover", 210),
        track("mock-26", "山谷里的晴天", "山间电台", "山野来信", "DailyAmber", 183),
        track("mock-27", "蓝色的晚霞", "白昼邮局", "漂流日记", "DailyIndigo", 227),
        track("mock-28", "今天也要快乐", "橘子海岸", "周末漫游", "HomeCloudFeature", 178),
        track("mock-29", "留给自己的夜晚", "城市留声", "城市微光", "FavoritesCover", 251, source: "本地"),
        track("mock-30", "明天见，微风", "林间微风", "晨间漫步", "DefaultPlaylistCover", 216),
    ]

    static let playlistDefinitions: [MockMusicCatalogData.PlaylistDefinition] = [
        ("rainy", "雨天与咖啡馆", "为下雨的午后准备的轻柔旋律", "HomeRadarFeature", ["mock-10", "mock-17", "mock-22", "mock-14", "mock-03", "mock-04", "mock-06", "mock-09", "mock-13", "mock-16", "mock-19", "mock-20", "mock-24", "mock-25", "mock-27", "mock-29"], 83_600),
        ("mountain", "远山与微风", "听见山野的宁静", "DefaultTrackCover", ["mock-09", "mock-15", "mock-21", "mock-26", "mock-01", "mock-02", "mock-04", "mock-07", "mock-12", "mock-19", "mock-25", "mock-27", "mock-30", "mock-22", "mock-23", "mock-08"], 54_200),
        ("seaside", "夏日海边散步", "沿着橙色海岸线慢慢走", "HomeCloudFeature", ["mock-11", "mock-18", "mock-23", "mock-28", "mock-01", "mock-02", "mock-06", "mock-08", "mock-12", "mock-25", "mock-26", "mock-27", "mock-30", "mock-09", "mock-07", "mock-21"], 106_000),
        ("midnight", "凌晨不眠电台", "陪你穿过安静的夜晚", "MineHeader", ["mock-20", "mock-24", "mock-29", "mock-16"], 192_000),
        ("slow", "不赶时间的周末", "把日子过得慢一点", "FavoritesCover", ["mock-12", "mock-19", "mock-25", "mock-08"], 63_100),
        ("letters", "未寄出的信", "藏在旧照片里的心事", "DefaultPlaylistCover", ["mock-13", "mock-19", "mock-16", "mock-03"], 29_800),
        ("bright", "阳光正好的早晨", "打开窗户开始崭新一天", "DailyAmber", ["mock-01", "mock-26", "mock-28", "mock-30"], 114_000),
        ("city", "城市漫游指南", "路灯、雨滴和城市微光", "MineHeader", ["mock-14", "mock-17", "mock-20", "mock-29"], 71_200),
        ("drifting", "漂流在蓝色天际", "轻轻漂向远方", "HomeRadarFeature", ["mock-22", "mock-27", "mock-09", "mock-05"], 46_900),
        ("forest", "森林深处的唱片", "清新自然的慢生活", "DefaultTrackCover", ["mock-21", "mock-15", "mock-07", "mock-26"], 50_700),
        ("roadtrip", "一整天的公路旅行", "打开车窗和好心情", "HomeCloudFeature", ["mock-18", "mock-23", "mock-08", "mock-28"], 92_500),
        ("starlight", "银河与月光", "夜空里的温柔诗篇", "FavoritesCover", ["mock-16", "mock-24", "mock-03", "mock-06"], 154_000),
        ("reading", "深度阅读的音乐", "专注学习的背景旋律", "DefaultPlaylistCover", ["mock-04", "mock-15", "mock-12", "mock-25"], 68_400),
        ("dusk", "晚霞收藏家", "收集黄昏的每一种颜色", "DailyRose", ["mock-27", "mock-23", "mock-06", "mock-14"], 44_700),
        ("morning-walk", "清晨散步计划", "步履轻盈的好声音", "HomeCloudFeature", ["mock-30", "mock-02", "mock-01", "mock-11"], 37_900),
        ("weekend-home", "宅家放空指南", "享受自己的安静角落", "DailyPeach", ["mock-25", "mock-12", "mock-07", "mock-19"], 25_600),
        ("blue", "蓝色深夜", "夜色与微凉的星光", "MineHeader", ["mock-24", "mock-20", "mock-29", "mock-27"], 121_000),
        ("good-mood", "把好心情带回家", "一天结束时的温柔收尾", "FavoritesCover", ["mock-28", "mock-30", "mock-26", "mock-12"], 58_300),
    ]

    private static func track(
        _ id: String,
        _ title: String,
        _ artist: String,
        _ album: String,
        _ artwork: String,
        _ duration: TimeInterval,
        quality: String = "SQ 无损",
        source: String? = nil
    ) -> TrackSummary {
        let lines = ["\(title)，慢慢响起", "沿着熟悉的小路向前走", "把一束温暖的光装进口袋", "在静静的时刻听见自己", "愿每一天都有新的旋律", "下一次相遇，我们再轻轻歌唱"]
        let lyrics = lines.enumerated().map { index, line in
            LyricLine(id: "\(id)-\(index)", time: Double(index) * 28, text: line)
        }
        return TrackSummary(id: id, title: title, artist: artist, album: album, artwork: artwork, duration: duration, qualityLabel: quality, sourceTag: source, lyrics: lyrics)
    }
}

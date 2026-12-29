enum MockMusicCatalogData {
    typealias PlaylistDefinition = (id: String, title: String, description: String, artwork: String, trackIDs: [String], playCount: Int)

    static let tracks: [TrackSummary] = [
        .init(id: "mock-01", title: "清晨的一束光", artist: "林间微风", album: "晨间漫步", artwork: "HomeCloudFeature", duration: 223, qualityLabel: "SQ 无损", sourceTag: "云盘", lyrics: MockLyricsData.lyrics(for: "mock-01")),
        .init(id: "mock-02", title: "在风中漫步", artist: "林间微风", album: "晨间漫步", artwork: "DailyAzure", duration: 198, qualityLabel: "Hi-Res", sourceTag: nil, lyrics: MockLyricsData.lyrics(for: "mock-02")),
        .init(id: "mock-03", title: "夜色与星光", artist: "北岛来信", album: "星河旅记", artwork: "FavoritesCover", duration: 246, qualityLabel: "SQ 无损", sourceTag: nil, lyrics: MockLyricsData.lyrics(for: "mock-03")),
        .init(id: "mock-04", title: "慢一点的时光", artist: "北岛来信", album: "星河旅记", artwork: "DailyViolet", duration: 212, qualityLabel: "极高", sourceTag: nil, lyrics: MockLyricsData.lyrics(for: "mock-04")),
        .init(id: "mock-05", title: "云端的讯号", artist: "橘子海岸", album: "云端漫游", artwork: "HomeRadarFeature", duration: 187, qualityLabel: "Hi-Res", sourceTag: "臻品", lyrics: MockLyricsData.lyrics(for: "mock-05")),
        .init(id: "mock-06", title: "晚风轻轻", artist: "橘子海岸", album: "云端漫游", artwork: "DailyRose", duration: 231, qualityLabel: "SQ 无损", sourceTag: nil, lyrics: MockLyricsData.lyrics(for: "mock-06")),
        .init(id: "mock-07", title: "给生活留白", artist: "山间电台", album: "慢生活", artwork: "DailyMint", duration: 206, qualityLabel: "SQ 无损", sourceTag: "本地", lyrics: MockLyricsData.lyrics(for: "mock-07")),
        .init(id: "mock-08", title: "周末的节奏", artist: "山间电台", album: "慢生活", artwork: "DailyAmber", duration: 174, qualityLabel: "极高", sourceTag: nil, lyrics: MockLyricsData.lyrics(for: "mock-08")),
    ] + MockHomeRecommendationData.tracks

    static let playlistDefinitions: [PlaylistDefinition] = [
        ("heart", "收藏心情", "温暖治愈的旋律合集", "FavoritesCover", ["mock-03", "mock-04", "mock-06", "mock-12", "mock-13", "mock-16", "mock-19", "mock-21", "mock-24", "mock-25", "mock-27", "mock-29", "mock-30", "mock-10", "mock-17", "mock-22"], 128_000),
        ("morning", "晨间出发", "轻快明亮的一天", "HomeCloudFeature", ["mock-01", "mock-02", "mock-08", "mock-09", "mock-11", "mock-12", "mock-15", "mock-21", "mock-23", "mock-25", "mock-26", "mock-28", "mock-30", "mock-07", "mock-18"], 76_500),
        ("night", "夜幕电台", "适合放空的深夜歌单", "HomeRadarFeature", ["mock-05", "mock-03", "mock-07", "mock-10", "mock-13", "mock-14", "mock-16", "mock-17", "mock-20", "mock-22", "mock-24", "mock-27", "mock-29", "mock-06", "mock-04"], 93_200),
        ("focus", "专注时光", "保持清晰节奏的背景乐", "DefaultPlaylistCover", ["mock-07", "mock-04", "mock-02"], 48_900),
        ("weekend", "周末出行", "随手播放的公路旋律", "HomeRadarFeature", ["mock-08", "mock-06", "mock-01"], 62_400),
        ("cloud", "云端收藏", "模拟云盘里的常听曲目", "HomeCloudFeature", ["mock-05", "mock-02", "mock-04"], 18_600),
    ]

    static let hotSearches = ["清晨", "夜色", "林间微风", "橘子海岸", "专注", "周末", "慢生活", "云端"]
    static let initialSearchHistory = ["晨间漫步", "北岛来信"]
}

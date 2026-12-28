enum MockMusicCatalogData {
    static let tracks: [TrackSummary] = [
        .init(id: "mock-01", title: "清晨的一束光", artist: "林间微风", album: "晨间漫步", artwork: "HomeCloudFeature", duration: 223),
        .init(id: "mock-02", title: "在风中漫步", artist: "林间微风", album: "晨间漫步", artwork: "HomeCloudFeature", duration: 198),
        .init(id: "mock-03", title: "夜色与星光", artist: "北岛来信", album: "星河旅记", artwork: "FavoritesCover", duration: 246),
        .init(id: "mock-04", title: "慢一点的时光", artist: "北岛来信", album: "星河旅记", artwork: "FavoritesCover", duration: 212),
        .init(id: "mock-05", title: "云端的讯号", artist: "橘子海岸", album: "云端漫游", artwork: "HomeRadarFeature", duration: 187),
        .init(id: "mock-06", title: "晚风轻轻", artist: "橘子海岸", album: "云端漫游", artwork: "HomeRadarFeature", duration: 231),
        .init(id: "mock-07", title: "给生活留白", artist: "山间电台", album: "慢生活", artwork: "DefaultTrackCover", duration: 206),
        .init(id: "mock-08", title: "周末的节奏", artist: "山间电台", album: "慢生活", artwork: "DefaultTrackCover", duration: 174),
    ]

    static let playlistDefinitions: [(id: String, title: String, description: String, artwork: String, trackIDs: [String])] = [
        ("heart", "收藏心动的旋律", "适合独处时的温柔旋律", "FavoritesCover", ["mock-03", "mock-01", "mock-06", "mock-04"]),
        ("cloud", "云端音乐漫游", "清晨与午后的轻松声音", "HomeCloudFeature", ["mock-01", "mock-02", "mock-05", "mock-07"]),
        ("radar", "发现同频好歌", "混合每日推荐与新鲜旋律", "HomeRadarFeature", ["mock-05", "mock-08", "mock-03", "mock-06"]),
        ("weekend", "周末慢生活", "留一点时间给自己", "DefaultPlaylistCover", ["mock-07", "mock-08", "mock-04"]),
    ]

    static let hotSearches = ["夜色与星光", "林间微风", "云端漫游", "晨间漫步", "晚风轻轻", "周末慢生活"]
}

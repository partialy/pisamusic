/// 音乐目录的数据边界。当前仅注入本地模拟实现，页面通过接口读取数据。
protocol MusicCatalogRepository {
    var home: HomeRecommendationFeed { get }
    var library: LibraryCatalog { get }
    var hotSearches: [String] { get }
    func search(_ query: String, source: MusicSearchSource) -> MusicSearchResults
    func collection(_ reference: MusicCollectionReference) -> MusicCollectionDetail?
}

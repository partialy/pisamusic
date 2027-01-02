import Foundation

/// 通用图片查看器的图片来源枚举（支持远程、本地文件、内存字节与内置资源）。
nonisolated enum PisaImageSource: Hashable, Sendable {
    case remote(URL, publicArtwork: Bool = false)
    case file(URL)
    case data(Data)
    case asset(String)
}

/// 单张预览图片描述。
nonisolated struct PisaImageViewerItem: Identifiable, Hashable, Sendable {
    let id: String
    let source: PisaImageSource
    var caption: String?

    init(id: String = UUID().uuidString, source: PisaImageSource, caption: String? = nil) {
        self.id = id
        self.source = source
        self.caption = caption
    }

    init(url: URL, publicArtwork: Bool = false, caption: String? = nil) {
        self.init(id: url.absoluteString, source: .remote(url, publicArtwork: publicArtwork), caption: caption)
    }

    init(fileURL: URL, caption: String? = nil) {
        self.init(id: fileURL.absoluteString, source: .file(fileURL), caption: caption)
    }
}

/// 查看器外观与交互开关。
nonisolated struct PisaImageViewerOptions: Sendable {
    var title: String
    var initialIndex: Int
    var allowsSaveToPhotos: Bool
    var allowsShare: Bool
    var maxDisplayPixels: Int
    var dismissOnSingleTap: Bool
    var dismissOnPullDown: Bool

    init(
        title: String = "查看图片",
        initialIndex: Int = 0,
        allowsSaveToPhotos: Bool = false,
        allowsShare: Bool = false,
        maxDisplayPixels: Int = 2048,
        dismissOnSingleTap: Bool = true,
        dismissOnPullDown: Bool = true
    ) {
        self.title = title
        self.initialIndex = max(0, initialIndex)
        self.allowsSaveToPhotos = allowsSaveToPhotos
        self.allowsShare = allowsShare
        self.maxDisplayPixels = max(256, maxDisplayPixels)
        self.dismissOnSingleTap = dismissOnSingleTap
        self.dismissOnPullDown = dismissOnPullDown
    }
}

/// 用于 `.fullScreenCover(item:)` / `.pisaImageViewer(_:)` 挂载的展示载荷。
nonisolated struct PisaImageViewerPresentation: Identifiable, Sendable {
    let id: UUID
    let items: [PisaImageViewerItem]
    let options: PisaImageViewerOptions

    init(items: [PisaImageViewerItem], options: PisaImageViewerOptions = .init()) {
        self.id = UUID()
        self.items = items
        self.options = options
    }

    init(item: PisaImageViewerItem, options: PisaImageViewerOptions = .init()) {
        self.init(items: [item], options: options)
    }
}

/// 侧栏功能入口，由窗口路由统一分发展示。
enum RootSidebarFeature: String, Hashable {
    case scan = "扫一扫"
    case recognition = "听歌识曲"
    case importPlaylists = "导入歌单"
    case contribution = "萤火计划"
    case klAuto = "KLAUTO"
    case contactAuthor = "联系作者"
    case feedback = "反馈"
    case linkImport = "链接导入"
    case checkUpdate = "检查更新"

    var title: String { rawValue }

    var symbol: String {
        switch self {
        case .scan: "qrcode.viewfinder"
        case .recognition: "mic"
        case .importPlaylists: "square.and.arrow.down"
        case .contribution: "square.and.arrow.up"
        case .klAuto: "crown.fill"
        case .contactAuthor, .feedback: "bubble.left"
        case .linkImport: "link"
        case .checkUpdate: "rocket"
        }
    }
}

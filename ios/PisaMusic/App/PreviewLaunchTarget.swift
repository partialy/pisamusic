#if DEBUG
import Foundation

/// 虚拟机可直接启动指定页面，便于抓取 UI 预览。
enum PreviewLaunchTarget: String {
    case library, search, searchResults, player, radio, discover, settings, playlist, redemption, thirdPartyAccounts, localMusic, cloud, contactAuthor

    static var selected: Self? {
        guard let argument = ProcessInfo.processInfo.arguments.first(where: { $0.hasPrefix("--preview-page=") }) else {
            return nil
        }
        return Self(rawValue: String(argument.dropFirst("--preview-page=".count)))
    }
}
#endif

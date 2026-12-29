import SwiftUI

struct RootToolbar: ToolbarContent {
    @Environment(AppRouter.self) private var router
    @Environment(PlayerPresentationCoordinator.self) private var presentation
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some ToolbarContent {
        ToolbarItem(placement: .topBarTrailing) {
            Button("搜索", systemImage: "magnifyingglass") {
                router.open(.search())
            }
        }

        ToolbarItem(placement: .topBarTrailing) {
            Menu {
                Button("通知", systemImage: "bell") { router.open(.notifications) }
                Button("播放器", systemImage: "music.note") { presentation.present(reduceMotion: reduceMotion) }
                Button("设置", systemImage: "gearshape") { router.open(.settings) }
            } label: {
                Label("菜单", systemImage: "line.3.horizontal")
            }
        }
    }
}

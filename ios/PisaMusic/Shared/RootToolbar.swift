import SwiftUI

struct RootToolbar: ToolbarContent {
    @Environment(AppRouter.self) private var router
    @Environment(PlayerPresentationCoordinator.self) private var presentation
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.usesSearchTab) private var usesSearchTab

    var body: some ToolbarContent {
        if !usesSearchTab {
            ToolbarItem(placement: .topBarTrailing) {
                Button {
                    router.open(.search())
                } label: {
                    Label { Text("搜索") } icon: { PisaIcon.image(for: "magnifyingglass") }
                }
            }
        }

        ToolbarItem(placement: .topBarTrailing) {
            Menu {
                Button { router.open(.notifications) } label: {
                    Label { Text("通知") } icon: { PisaIcon.image(for: "bell") }
                }
                Button { presentation.present(reduceMotion: reduceMotion) } label: {
                    Label { Text("播放器") } icon: { PisaIcon.image(for: "music.note") }
                }
                Button { router.open(.settings) } label: {
                    Label { Text("设置") } icon: { PisaIcon.image(for: "gearshape") }
                }
            } label: {
                Label { Text("菜单") } icon: { PisaIcon.image(for: "line.3.horizontal") }
            }
        }
    }
}

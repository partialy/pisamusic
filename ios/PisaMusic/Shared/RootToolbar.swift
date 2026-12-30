import SwiftUI

/// 根页面标题使用系统工具栏按钮，由导航栏负责返回按钮的共享背景过渡。
struct RootTitleToolbarItem: ToolbarContent {
    let tab: AppTab
    let onTap: () -> Void

    var body: some ToolbarContent {
        ToolbarItem(placement: .topBarLeading) {
            Button(action: onTap) {
                Text(tab.title)
                    .font(.headline.weight(.semibold))
                    .foregroundStyle(PisaTheme.text)
                    .fixedSize(horizontal: true, vertical: false)
            }
            .accessibilityIdentifier("root.toolbar.title")
        }
        .sharedBackgroundVisibility(.visible)
    }
}

struct RootToolbar: ToolbarContent {
    var libraryProfile: LibraryProfile? = nil
    var menuViewportSize: CGSize = .zero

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
            if let libraryProfile {
                LibrarySidebarMenu(profile: libraryProfile, viewportSize: menuViewportSize)
            } else {
                defaultMenu
            }
        }
    }

    private var defaultMenu: some View {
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

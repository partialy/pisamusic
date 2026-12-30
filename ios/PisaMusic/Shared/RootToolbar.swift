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
    @Environment(AppRouter.self) private var router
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
            RootSidebarMenu()
        }
    }
}

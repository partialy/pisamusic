import SwiftUI

extension EnvironmentValues {
    @Entry var rootSidebarViewportSize: CGSize = .zero
}

/// 使用系统锚点呈现富内容卡片，菜单关闭后再进入原生导航栈。
struct RootSidebarMenu: View {
    @Environment(AppRouter.self) private var router
    @Environment(RootSidebarStore.self) private var sidebar
    @Environment(AccountSessionStore.self) private var account
    @Environment(\.openAccount) private var openAccount
    @Environment(\.openAccountFeature) private var openAccountFeature
    @Environment(\.rootSidebarViewportSize) private var viewportSize
    @State private var isPresented = false
    @State private var sourceTab: AppTab?
    @State private var pendingRoute: AppRoute?

    private var cardWidth: CGFloat {
        let width = viewportSize.width > 0 ? viewportSize.width : PhoneLayoutPreview.size.width
        return min(380, max(260, width - 32))
    }

    private var cardHeight: CGFloat {
        let height = viewportSize.height > 0 ? viewportSize.height : 620
        return min(582, max(240, height - 16))
    }

    var body: some View {
        Button {
            sourceTab = router.selectedTab
            isPresented = true
        } label: {
            Label { Text("菜单") } icon: { PisaIcon.image(for: "line.3.horizontal") }
        }
        .accessibilityIdentifier("library.sidebar.button")
        .popover(isPresented: $isPresented, attachmentAnchor: .rect(.bounds), arrowEdge: .top) {
            RootSidebarPanel(
                profile: account.profile,
                isSignedIn: account.isSignedIn,
                avatarAsset: account.avatarAsset,
                unreadShortcuts: sidebar.unreadShortcuts,
                onSelect: select
            )
            .frame(width: cardWidth, height: cardHeight)
            .background {
                if !GlassRenderingSupport.hasLiquidGlassGPU {
                    RoundedRectangle(cornerRadius: 28, style: .continuous)
                        .fill(PisaTheme.mutedSurface)
                        .overlay {
                            RoundedRectangle(cornerRadius: 28, style: .continuous)
                                .strokeBorder(PisaTheme.tertiary.opacity(0.2), lineWidth: 1)
                        }
                        .shadow(color: .black.opacity(0.12), radius: 12, y: 4)
                }
            }
            .presentationCompactAdaptation(.popover)
            .onDisappear(perform: completeSelection)
        }
    }

    private func select(_ route: AppRoute) {
        sidebar.markRead(route)
        pendingRoute = route
        isPresented = false
    }

    private func completeSelection() {
        let route = pendingRoute
        let origin = sourceTab
        pendingRoute = nil
        sourceTab = nil
        if let route, let origin, router.selectedTab == origin {
            if route == .account {
                openAccount()
            } else if route == .sidebarFeature(.importPlaylists) {
                openAccountFeature(.thirdPartyAccounts)
            } else {
                router.open(route)
            }
        }
    }
}

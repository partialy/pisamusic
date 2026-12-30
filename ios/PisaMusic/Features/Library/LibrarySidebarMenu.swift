import SwiftUI

/// 使用系统锚点呈现富内容卡片，菜单关闭后再进入原生导航栈。
struct LibrarySidebarMenu: View {
    let profile: LibraryProfile
    let viewportSize: CGSize

    @Environment(AppRouter.self) private var router
    @State private var isPresented = false
    @State private var pendingRoute: AppRoute?
    @State private var unreadShortcuts: Set<AppRoute> = [.settings, .account]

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
            isPresented = true
        } label: {
            Label { Text("菜单") } icon: { PisaIcon.image(for: "line.3.horizontal") }
        }
        .accessibilityIdentifier("library.sidebar.button")
        .popover(isPresented: $isPresented, attachmentAnchor: .rect(.bounds), arrowEdge: .top) {
            LibrarySidebarPanel(
                profile: profile,
                unreadShortcuts: unreadShortcuts,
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
        unreadShortcuts.remove(route)
        pendingRoute = route
        isPresented = false
    }

    private func completeSelection() {
        guard let route = pendingRoute else { return }
        pendingRoute = nil
        if router.selectedTab == .library {
            router.open(route)
        }
    }
}

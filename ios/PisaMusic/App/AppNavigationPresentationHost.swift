import SwiftUI

/// 窗口级详情和设置层覆盖在原生导航上，保留主 Tab、返回栈及迷你播放器的布局。
struct AppNavigationPresentationHost: View {
    let catalog: any MusicCatalogRepository
    let compact: Bool
    let tabSearch: SearchViewModel

    @Environment(AppRouter.self) private var router
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private var presentationAnimation: Animation {
        reduceMotion ? .easeInOut(duration: 0.15) : .easeInOut(duration: 0.30)
    }

    var body: some View {
        GeometryReader { geometry in
            let drawerEnabled = !compact && geometry.size.width >= 680 && !dynamicTypeSize.isAccessibilitySize
            let hasOverlay = router.detailDrawerRoute != nil || router.settingsPresented

            AppTabNavigation(catalog: catalog, compact: compact, tabSearch: tabSearch)
                .allowsHitTesting(!hasOverlay)
                .accessibilityHidden(hasOverlay)
                .overlay(alignment: .trailing) {
                    presentationLayers(width: geometry.size.width)
                        .allowsHitTesting(hasOverlay)
                }
                .onChange(of: drawerEnabled, initial: true) { _, enabled in
                    var transaction = Transaction(animation: nil)
                    transaction.disablesAnimations = true
                    withTransaction(transaction) {
                        router.configureDetailDrawer(enabled: enabled)
                    }
                }
        }
    }

    private func presentationLayers(width: CGFloat) -> some View {
        @Bindable var router = router

        return ZStack(alignment: .trailing) {
            if router.detailDrawerRoute != nil {
                Color.black.opacity(0.24)
                    .ignoresSafeArea(.container)
                    .onTapGesture(perform: router.closeDetailDrawer)
                    .accessibilityHidden(true)
                    .transition(.opacity)
                    .zIndex(1)
            }

            if let route = router.detailDrawerRoute {
                DetailSideDrawer(width: min(430, width), onClose: router.closeDetailDrawer) {
                    TabNavigationStack(path: $router.detailDrawerPath, catalog: catalog, tracksRootViewport: false) {
                        AppRouteDestination(route: route, catalog: catalog, onClose: router.closeDetailDrawer)
                    }
                }
                .id(route)
                .onDisappear(perform: router.clearClosedDetailDrawerPath)
                .allowsHitTesting(!router.settingsPresented)
                .accessibilityHidden(router.settingsPresented)
                .transition(reduceMotion ? .opacity : .move(edge: .trailing))
                .zIndex(2)
            }

            if router.settingsPresented {
                TabNavigationStack(path: $router.settingsPath, catalog: catalog, tracksRootViewport: false) {
                    SettingsView(library: catalog.library, onExit: router.closeSettings)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background {
                    PisaTheme.canvas.ignoresSafeArea()
                }
                .environment(\.dockScrollMargin, 0)
                .transition(reduceMotion ? .opacity : .move(edge: .trailing))
                .zIndex(3)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .trailing)
        .animation(presentationAnimation, value: router.detailDrawerRoute)
        .animation(presentationAnimation, value: router.settingsPresented)
    }
}

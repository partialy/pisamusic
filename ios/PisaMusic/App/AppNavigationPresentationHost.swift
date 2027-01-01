import SwiftUI

/// 窗口级详情、设置及独立页面覆盖在原生导航上，保留进入前的返回栈与布局。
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
            let hasOverlay = router.detailDrawerRoute != nil || router.settingsPresented || router.contactAuthorPresented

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
                .allowsHitTesting(!router.settingsPresented && !router.contactAuthorPresented)
                .accessibilityHidden(router.settingsPresented || router.contactAuthorPresented)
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
                .allowsHitTesting(!router.contactAuthorPresented)
                .accessibilityHidden(router.contactAuthorPresented)
                .transition(reduceMotion ? .opacity : .move(edge: .trailing))
                .zIndex(3)
            }

            if router.contactAuthorPresented {
                ContactAuthorView(onClose: router.closeContactAuthor)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .environment(\.dockScrollMargin, 0)
                    .transition(reduceMotion ? .opacity : .move(edge: .trailing))
                    .zIndex(4)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .trailing)
        .animation(presentationAnimation, value: router.detailDrawerRoute)
        .animation(presentationAnimation, value: router.settingsPresented)
        .animation(presentationAnimation, value: router.contactAuthorPresented)
    }
}

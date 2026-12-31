import SwiftUI

/// 窗口级详情和设置层覆盖在原生导航上，保留主 Tab、返回栈及迷你播放器的布局。
struct AppNavigationPresentationHost: View {
    let catalog: any MusicCatalogRepository
    let compact: Bool
    let tabSearch: SearchViewModel

    @Environment(AppRouter.self) private var router
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private var presentationAnimation: Animation? {
        reduceMotion ? .easeInOut(duration: 0.15) : .easeInOut(duration: 0.30)
    }

    var body: some View {
        @Bindable var router = router
        GeometryReader { geometry in
            let drawerEnabled = !compact && geometry.size.width >= 680 && !dynamicTypeSize.isAccessibilitySize
            let drawerRoute = drawerEnabled && router.activeRoute?.usesCollectionDrawer == true ? router.activeRoute : nil
            let hasOverlay = drawerRoute != nil || router.settingsPresented

            ZStack(alignment: .trailing) {
                AppTabNavigation(
                    catalog: catalog, compact: compact,
                    collectionDrawerEnabled: drawerEnabled, tabSearch: tabSearch
                )
                .allowsHitTesting(!hasOverlay)
                .accessibilityHidden(hasOverlay)

                if drawerRoute != nil {
                    Color.black.opacity(0.24)
                        .ignoresSafeArea(.container)
                        .onTapGesture(perform: router.closeCollectionDrawer)
                        .accessibilityHidden(true)
                        .transition(.opacity)
                        .zIndex(1)
                }

                if let drawerRoute {
                    CollectionSideDrawer(
                        route: drawerRoute, catalog: catalog,
                        width: min(430, geometry.size.width),
                        onClose: router.closeCollectionDrawer
                    )
                    .id(drawerRoute)
                    .allowsHitTesting(!router.settingsPresented)
                    .accessibilityHidden(router.settingsPresented)
                    .transition(reduceMotion ? .opacity : .move(edge: .trailing))
                    .zIndex(2)
                }

                if router.settingsPresented {
                    TabNavigationStack(path: $router.settingsPath, catalog: catalog) {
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
            .animation(presentationAnimation, value: drawerRoute)
            .animation(presentationAnimation, value: router.settingsPresented)
        }
    }
}

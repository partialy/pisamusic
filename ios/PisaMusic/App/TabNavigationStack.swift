import SwiftUI

struct TabNavigationStack<Content: View>: View {
    @State private var rootViewportSize: CGSize = .zero
    @Binding var path: [AppRoute]
    let catalog: any MusicCatalogRepository
    var tracksRootViewport = true
    @ViewBuilder var content: () -> Content

    var body: some View {
        NavigationStack(path: $path) {
            content()
                .onGeometryChange(for: CGSize.self) { $0.size } action: { size in
                    if tracksRootViewport && rootViewportSize != size {
                        rootViewportSize = size
                    }
                }
                .environment(\.rootSidebarViewportSize, rootViewportSize)
                .navigationDestination(for: AppRoute.self) { route in
                    AppRouteDestination(route: route, catalog: catalog)
                }
        }
    }

}

import SwiftUI

/// 抽屉入口由窗口路由处理，其余入口沿用原生 NavigationLink。
struct AppRouteLink<Label: View>: View {
    let route: AppRoute
    @ViewBuilder var label: () -> Label

    @Environment(AppRouter.self) private var router: AppRouter?

    var body: some View {
        if let router, router.presentsDetailDrawer(route) {
            Button { router.open(route) } label: { label().contentShape(Rectangle()) }
        } else {
            NavigationLink(value: route) { label().contentShape(Rectangle()) }
        }
    }
}

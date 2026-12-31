import SwiftUI

struct FeaturePlaceholderView: View {
    let route: AppRoute
    var onClose: (() -> Void)? = nil

    var body: some View {
        ContentUnavailableView {
            Label { Text(route.title) } icon: { PisaIcon(route.symbol, size: 42) }
        } description: {
            Text("功能正在开发中")
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(PisaTheme.canvas)
        .pisaDetailNavigation(title: route.title, onClose: onClose)
    }
}

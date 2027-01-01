import SwiftUI

struct FeaturePlaceholderView: View {
    let route: AppRoute

    var body: some View {
        ContentUnavailableView {
            Label { Text(route.title) } icon: { PisaIcon(route.symbol, size: 42) }
        } description: {
            Text("功能正在开发中")
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .navigationTitle(route.title)
        .navigationBarTitleDisplayMode(.inline)
    }
}

import SwiftUI

struct FeaturePlaceholderView: View {
    let route: AppRoute

    var body: some View {
        ContentUnavailableView(
            route.title,
            systemImage: route.symbol,
            description: Text("功能正在开发中")
        )
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .navigationTitle(route.title)
        .navigationBarTitleDisplayMode(.inline)
    }
}

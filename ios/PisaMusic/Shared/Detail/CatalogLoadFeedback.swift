import SwiftUI

struct CatalogLoadFeedback: View {
    let title: String
    let failed: Bool
    let retry: () async -> Void

    var body: some View {
        if failed {
            ContentUnavailableView {
                Label("\(title)加载失败", systemImage: "exclamationmark.circle")
            } actions: {
                Button("重试") { Task { await retry() } }.buttonStyle(.bordered)
            }
        } else {
            ProgressView("正在加载\(title)…")
                .frame(maxWidth: .infinity, minHeight: 80)
        }
    }
}

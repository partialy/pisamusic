import SwiftUI

struct TrackListNextPage {
    let offset: Int
    let isLoading: Bool
    let failed: Bool
    let load: () async -> Void
}

/// 在惰性列表末尾触发分页，失败时只在列表末尾提供重试。
struct TrackListPagingFooter: View {
    let page: TrackListNextPage
    @State private var isVisible = false

    var body: some View {
        ZStack {
            if page.isLoading {
                ProgressView("正在加载…")
            } else if page.failed {
                Button("重试") { Task { await page.load() } }
                    .buttonStyle(.bordered)
            }
        }
        .frame(maxWidth: .infinity, minHeight: 28)
        .onScrollVisibilityChange(threshold: 0.1) { isVisible = $0 }
        .task(id: isVisible) {
            guard isVisible, !page.isLoading, !page.failed else { return }
            await page.load()
        }
    }
}

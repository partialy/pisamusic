import SwiftUI

/// 搜索结果的歌单、歌手详情共用沉浸式详情页与自动分页组件。
struct SearchCollectionView: View {
    let summary: MusicCollectionSummary
    let repository: any MusicSearchLoading
    var onClose: (() -> Void)?
    @State private var resource = HomeCatalogResource<HomeTrackPage>()

    var body: some View {
        Group {
            if let page = resource.value {
                let next = page.nextOffset.map {
                    TrackListNextPage(offset: $0, isLoading: resource.isLoading, failed: resource.failed, load: loadMore)
                }
                MusicCollectionView(detail: .init(summary: summary, tracks: page.tracks), onClose: onClose, nextPage: next)
            } else {
                HomeCatalogFeedback(title: summary.title, failed: resource.failed) { await load(force: true) }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .pisaDetailNavigation(title: summary.title, onClose: onClose)
            }
        }
        .task(id: summary.reference) { await load() }
    }

    private func load(force: Bool = false) async {
        await resource.load(force: force) {
            try await repository.collectionTracks(summary.reference, offset: 0)
        }
    }

    private func loadMore() async {
        guard let page = resource.value, let offset = page.nextOffset else { return }
        await resource.load(force: true) {
            try await page.appending(repository.collectionTracks(summary.reference, offset: offset))
        }
    }
}

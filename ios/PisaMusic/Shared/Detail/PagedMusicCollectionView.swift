import SwiftUI

/// 首页与搜索共用歌曲集合加载、分页、失败反馈及详情布局。
struct PagedMusicCollectionView: View {
    let summary: MusicCollectionSummary
    let resource: CatalogResource<CatalogTrackPage>
    let onClose: (() -> Void)?
    let load: (Bool) async -> Void
    let loadNext: () async -> Void
    var refreshWhenRoutingChanges = true
    @Environment(\.bootstrapStore) private var bootstrapStore
    @State private var loadedRouting: CatalogRoutingKey?

    private struct LoadKey: Hashable {
        let reference: MusicCollectionReference
        let routing: CatalogRoutingKey?
    }

    var body: some View {
        Group {
            if let page = resource.value {
                let next = page.nextOffset.map {
                    TrackListNextPage(offset: $0, isLoading: resource.isLoading, failed: resource.failed, load: loadNext)
                }
                MusicCollectionView(detail: .init(summary: summary, tracks: page.tracks), onClose: onClose, nextPage: next)
            } else {
                CatalogLoadFeedback(title: summary.title, failed: resource.failed) { await load(true) }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .pisaDetailNavigation(title: summary.title, onClose: onClose)
            }
        }
        .task(id: LoadKey(reference: summary.reference, routing: refreshWhenRoutingChanges ? bootstrapStore?.catalogRoutingKey : nil)) {
            if refreshWhenRoutingChanges, let routing = bootstrapStore?.catalogRoutingKey {
                if let loadedRouting, loadedRouting != routing { resource.invalidate() }
                loadedRouting = routing
            }
            await load(false)
        }
    }
}

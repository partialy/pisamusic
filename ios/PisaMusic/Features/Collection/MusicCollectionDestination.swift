import SwiftUI

/// 普通导航页和 iPad 侧拉面板共享同一份详情解析及业务内容。
struct MusicCollectionDestination: View {
    let route: AppRoute
    let catalog: any MusicCatalogRepository
    var onClose: (() -> Void)? = nil

    @Environment(AccountLibraryStore.self) private var accountLibrary

    var body: some View {
        if let reference = route.collectionReference, LibraryPlaylistStore.localID(reference) != nil {
            LocalPlaylistDestination(reference: reference, onClose: onClose)
        } else if let reference = route.collectionReference,
                  let detail = accountLibrary.detail(reference) ?? catalog.collection(reference) {
            MusicCollectionView(detail: detail, onClose: onClose)
        } else {
            FeaturePlaceholderView(route: route, onClose: onClose)
        }
    }
}

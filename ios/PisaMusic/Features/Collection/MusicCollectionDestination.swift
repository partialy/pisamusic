import SwiftUI

/// 普通导航页和 iPad 侧拉面板共享同一份详情解析及业务内容。
struct MusicCollectionDestination: View {
    let route: AppRoute
    let catalog: any MusicCatalogRepository
    var onClose: (() -> Void)? = nil

    @Environment(LibraryPlaylistStore.self) private var libraryPlaylists

    var body: some View {
        if let reference = route.collectionReference,
           let detail = libraryPlaylists.detail(reference) ?? catalog.collection(reference) {
            MusicCollectionView(detail: detail, onClose: onClose)
        } else {
            FeaturePlaceholderView(route: route)
                .toolbar {
                    if let onClose {
                        ToolbarItem(placement: .topBarLeading) {
                            Button(action: onClose) { PisaIcon("chevron.left", size: 22) }
                                .accessibilityLabel("返回")
                        }
                    }
                }
        }
    }
}

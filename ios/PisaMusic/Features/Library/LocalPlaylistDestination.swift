import SwiftUI

struct LibraryPlaylistDirectory: View {
    let catalogPlaylists: [MusicCollectionSummary]
    var onClose: (() -> Void)?
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.dynamicTypeSize) private var dynamicType
    @State private var tab: LibraryPlaylistTab = .local
    @State private var offset: CGFloat = 0
    @State private var width: CGFloat = 0

    var body: some View {
        PisaDetailScroll(maximumTrackedOffset: 88, onOffsetChange: { offset = $0 }) {
            LibraryPlaylistSection(catalogPlaylists: catalogPlaylists,
                layout: .init(viewportWidth: width, isRegularWidth: sizeClass == .regular, isAccessibilitySize: dynamicType.isAccessibilitySize),
                tab: $tab)
                .padding(.horizontal, 18)
                .padding(.vertical, 12)
        }
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
        .background(PisaTheme.canvas)
        .pisaDetailNavigation(title: "我的歌单", chrome: .scrolling(offset: offset), onClose: onClose)
    }
}

struct LocalPlaylistDestination: View {
    let reference: MusicCollectionReference
    var onClose: (() -> Void)?
    @Environment(LibraryPlaylistStore.self) private var playlists
    @State private var detail: MusicCollectionDetail?
    @State private var error: String?
    @State private var retry = 0

    var body: some View {
        Group {
            if let detail {
                MusicCollectionView(detail: detail, onClose: onClose, localPlaylist: reference)
            } else {
                VStack {
                    if let error {
                        ContentUnavailableView("本地歌单不可用", systemImage: "music.note.list", description: Text(error))
                        Button("重试") { retry += 1 }.buttonStyle(.bordered)
                    } else { ProgressView("正在读取歌单") }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .pisaDetailNavigation(title: "本地歌单", chrome: .scrolling(offset: 0), onClose: onClose)
            }
        }
        .task(id: [playlists.revision(for: reference), retry]) {
            do {
                let result = try await playlists.detail(reference)
                try Task.checkCancellation()
                detail = result
                error = result == nil ? "歌单已移除" : nil
            } catch is CancellationError {} catch {
                detail = nil
                self.error = error.localizedDescription
            }
        }
    }
}

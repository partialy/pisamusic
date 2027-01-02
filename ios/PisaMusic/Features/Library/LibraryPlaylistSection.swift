import SwiftUI

struct LibraryPlaylistSection: View {
    let catalogPlaylists: [MusicCollectionSummary]
    let layout: LibraryDashboardLayout
    @Binding var tab: LibraryPlaylistTab

    @Environment(AccountLibraryStore.self) private var accountLibrary
    @Environment(LibraryPlaylistStore.self) private var localStore
    @Environment(CollectionFavoritesStore.self) private var favoriteStore
    @Environment(AppRouter.self) private var router
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var query = ""
    @State private var displayMode: LibraryPlaylistDisplayMode = .grid
    @State private var managing = false
    @State private var selected: Set<MusicCollectionReference> = []
    @State private var newTitle = ""
    @State private var isCreating = false
    @State private var pendingRemoval: Set<MusicCollectionReference> = []
    @State private var removalDialog: PisaDialog?
    @State private var notice: PisaMessage?

    private var local: [MusicCollectionSummary] { localStore.collections(in: catalogPlaylists) }
    private var favorites: [MusicCollectionSummary] { accountLibrary.isActive ? accountLibrary.collected : favoriteStore.favorites }
    private var collections: [MusicCollectionSummary] {
        switch tab {
        case .local: local
        case .favorites: favorites
        case .synced: accountLibrary.owned
        }
    }
    private var filtered: [MusicCollectionSummary] {
        let term = query.trimmingCharacters(in: .whitespacesAndNewlines)
        return term.isEmpty ? collections : collections.filter {
            $0.title.localizedCaseInsensitiveContains(term) || $0.subtitle.localizedCaseInsensitiveContains(term)
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            LibraryPlaylistToolbar(
                tab: $tab, query: $query, displayMode: $displayMode, managing: $managing,
                localCount: local.count, favoriteCount: favorites.count, syncedCount: accountLibrary.isActive ? accountLibrary.owned.count : nil, selectedCount: selected.count,
                onCreate: { newTitle = ""; isCreating = true },
                onRemove: { requestRemoval(selected) }
            )
            .pisaTextPrompt("新建歌单", isPresented: $isCreating, text: $newTitle, placeholder: "歌单名称", confirmTitle: "创建") { title in
                let target = tab
                Task {
                    do {
                        if target == .synced { try await accountLibrary.create(title: title) }
                        else { _ = try await localStore.create(title: title) }
                        query = ""
                    } catch { notice = .init(error.localizedDescription, tone: .error) }
                }
            }

            if tab == .synced && accountLibrary.isMutating { ProgressView("正在同步歌单") }
            if tab == .local && localStore.isLoading { ProgressView("正在读取本地歌单") }
            if tab == .local, let error = localStore.error {
                Button(error + "，点击重试") { Task { await localStore.restore() } }
            }
            if filtered.isEmpty {
                ContentUnavailableView(
                    query.isEmpty ? "暂无歌单" : "未找到歌单",
                    systemImage: "music.note.list",
                    description: Text(query.isEmpty ? "你的歌单会显示在这里" : "试试其他关键词")
                )
                .frame(maxWidth: .infinity, minHeight: 180)
            } else if displayMode == .grid {
                LazyVGrid(
                    columns: Array(repeating: GridItem(.flexible(), spacing: 14), count: layout.playlistColumnCount),
                    alignment: .leading, spacing: 18
                ) {
                    ForEach(filtered) { item($0) }
                }
            } else {
                LazyVStack(spacing: 0) {
                    ForEach(filtered) { collection in
                        item(collection)
                        Divider().padding(.leading, 66)
                    }
                }
            }
        }
        .onChange(of: accountLibrary.isActive) { _, active in
            if !active && tab == .synced { tab = .local }
        }
        .onChange(of: tab) { _, _ in
            managing = false
            selected.removeAll()
        }
        .onChange(of: managing) { _, enabled in
            if !enabled { selected.removeAll() }
        }
        .onChange(of: filtered.map(\.reference)) { _, references in
            selected.formIntersection(references)
        }
        .pisaDialog($removalDialog)
        .pisaToast($notice)
    }

    private func item(_ collection: MusicCollectionSummary) -> some View {
        LibraryPlaylistItem(
            collection: collection,
            displayMode: displayMode,
            managing: managing,
            selected: selected.contains(collection.reference),
            onActivate: {
                if managing {
                    if selected.contains(collection.reference) {
                        selected.remove(collection.reference)
                    } else {
                        selected.insert(collection.reference)
                    }
                } else {
                    router.open(.collection(collection))
                }
            },
            onRemove: { requestRemoval([collection.reference]) }
        )
    }

    private func requestRemoval(_ references: Set<MusicCollectionReference>) {
        guard !references.isEmpty else { return }
        pendingRemoval = references
        removalDialog = PisaDialog(
            title: tab == .favorites ? "取消收藏" : "移除歌单",
            message: "确认移除选中的 \(references.count) 个歌单？",
            confirmTitle: "移除",
            destructive: true,
            onCancel: { pendingRemoval.removeAll() },
            onConfirm: removePending
        )
    }

    private func removePending() {
        let references = pendingRemoval
        let target = tab
        pendingRemoval.removeAll()
        Task {
            do {
                switch target {
                case .local:
                    try await localStore.remove(references)
                case .synced:
                    if accountLibrary.isActive { try await accountLibrary.remove(references) }
                case .favorites:
                    if accountLibrary.isActive { try await accountLibrary.remove(references) }
                    else {
                        for collection in favorites where references.contains(collection.reference) { favoriteStore.toggle(collection) }
                    }
                }
                selected.subtract(references)
            } catch { notice = .init(error.localizedDescription, tone: .error) }
        }
    }
}

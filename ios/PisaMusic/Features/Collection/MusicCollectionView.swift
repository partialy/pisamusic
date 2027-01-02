import SwiftUI

struct MusicCollectionView: View {
    let detail: MusicCollectionDetail
    var onClose: (() -> Void)? = nil
    var nextPage: TrackListNextPage? = nil
    var localPlaylist: MusicCollectionReference? = nil
    private enum ManagementSheet: String, Identifiable {
        case reorder, localSongs
        var id: Self { self }
    }
    @Environment(LibraryPlaylistStore.self) private var localPlaylists: LibraryPlaylistStore?
    @Environment(LocalMusicStore.self) private var localMusic: LocalMusicStore?
    @Environment(\.openAddTracks) private var openAddTracks
    @State private var removalDialog: PisaDialog?
    @State private var managementSheet: ManagementSheet?
    @State private var renamePresented = false
    @State private var newTitle = ""
    @Environment(PlaybackStore.self) private var playback
    @Environment(AccountLibraryStore.self) private var accountLibrary
    @Environment(\.postMessage) private var postMessage
    @Environment(CollectionFavoritesStore.self) private var favorites
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var state = CollectionDetailState()
    @State private var scrollOffset: CGFloat = 0
    @State private var heroTopInset: CGFloat = 0
    @FocusState private var searchFocused: Bool

    private var isPlaylist: Bool {
        if case .playlist = detail.summary.reference { return true }
        return false
    }

    private var isThirdPartyFavorites: Bool {
        if case .thirdPartyFavorites = detail.summary.reference { return true }
        return false
    }

    private var isAccountOwnedPlaylist: Bool {
        accountLibrary.isActive && detail.summary.syncItemType == "user_playlist"
    }

    private var isEditablePlaylist: Bool {
        localPlaylist != nil || isAccountOwnedPlaylist
    }

    private var excludedPlaylistReference: MusicCollectionReference? {
        localPlaylist ?? (isAccountOwnedPlaylist ? detail.summary.reference : nil)
    }

    private var canTogglePlaylistFavorite: Bool {
        guard isPlaylist && !isEditablePlaylist else { return false }
        if accountLibrary.isActive {
            return AccountLibraryStore.normalizedPlaylistSyncKey(for: detail.summary) != nil
        }
        return true
    }

    private var usesImmersiveHero: Bool { sizeClass == .compact || onClose != nil }

    private var tracks: [TrackSummary] { state.visibleTracks(in: detail.tracks) }
    private var animation: Animation? { reduceMotion ? nil : .snappy(duration: 0.28) }

    var body: some View {
        GeometryReader { geometry in
            let width = min(geometry.size.width, 680)
            let wide = geometry.size.width >= 600 && geometry.size.width > geometry.size.height
            let maxHeroHeight = wide ? max(180, geometry.size.height * 0.40) : 340
            let totalHeroHeight = min(maxHeroHeight, max(200, width * 0.87))
            let heroHeight = usesImmersiveHero ? max(120, totalHeroHeight - heroTopInset) : totalHeroHeight
            let chrome = PisaDetailChrome.artwork(
                offset: scrollOffset, height: heroHeight, immersive: usesImmersiveHero, searching: state.isSearching
            )
            let titleWidth = sizeClass == .regular
                ? min(160, max(76, (geometry.size.width - 530) / 2))
                : min(180, max(72, geometry.size.width - 220))

            ScrollViewReader { reader in
                collectionScroll(width: width, heroHeight: heroHeight, reader: reader)
                    .background(alignment: .top) {
                        if usesImmersiveHero && !state.isSearching {
                            immersiveBackdrop(totalHeight: totalHeroHeight, viewportHeight: geometry.size.height)
                        }
                    }
                    .pisaDetailNavigation(
                        title: detail.summary.title,
                        chrome: chrome,
                        titleWidth: titleWidth,
                        titleAccessibilityLabel: "回到歌单顶部",
                        backIdentifier: "collection.drawer.back",
                        onClose: onClose.map { close in
                            {
                                searchFocused = false
                                close()
                            }
                        },
                        onTitleTap: {
                            withAnimation(animation) {
                                reader.scrollTo(state.isSearching ? "collection.actions" : "collection.header", anchor: .top)
                            }
                        }
                    ) {
                        collectionToolbarActions
                    }
            }
        }
        .background(PisaTheme.canvas)
        .foregroundStyle(PisaTheme.text)
        .pisaDialog($removalDialog)
        .pisaTextPrompt("重命名歌单", isPresented: $renamePresented, text: $newTitle, placeholder: "歌单名称", confirmTitle: "保存") { title in
            if let localPlaylist, let localPlaylists {
                Task { await updateLocal { try await localPlaylists.rename(localPlaylist, title: title) } }
            } else if isAccountOwnedPlaylist {
                Task { await updateLocal { try await accountLibrary.renamePlaylist(detail.summary.reference, title: title) } }
            }
        }
        .sheet(item: $managementSheet) { sheet in
            PisaModal(size: .form, phoneDetents: [.medium, .large]) {
                switch sheet {
                case .reorder:
                    LocalPlaylistOrderSheet(tracks: detail.tracks) { songs in
                        if let localPlaylist, let localPlaylists {
                            try await localPlaylists.reorder(songs, in: localPlaylist)
                        } else if isAccountOwnedPlaylist {
                            try await accountLibrary.reorderTracks(songs, in: detail.summary.reference)
                        }
                    }
                case .localSongs:
                    LocalMusicSelectionSheet(title: "添加本地歌曲", subtitle: detail.summary.title,
                        tracks: localMusic?.tracks ?? [], actionTitle: "添加") { songs in
                        guard let localPlaylist, let localPlaylists else { return }
                        Task {
                            await updateLocal {
                                let result = try await localPlaylists.append(songs, to: localPlaylist)
                                postMessage(result.message(target: "歌单"))
                            }
                        }
                    }
                }
            }
        }
    }

    private func immersiveBackdrop(totalHeight: CGFloat, viewportHeight: CGFloat) -> some View {
        // 背景独立扩展到完整顶端，滚动列表仍保留导航安全区，吸顶操作栏因此不会被遮挡。
        GeometryReader { full in
            CollectionHeroArtwork(
                summary: detail.summary, height: totalHeight,
                scrollOffset: scrollOffset, immersive: true
            )
            .offset(y: -scrollOffset)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .clipped()
            .onGeometryChange(for: CGFloat.self) { proxy in
                max(0, proxy.size.height - viewportHeight)
            } action: { inset in
                heroTopInset = inset
            }
        }
        .ignoresSafeArea(.container, edges: .top)
        .allowsHitTesting(false)
    }

    private func collectionScroll(width: CGFloat, heroHeight: CGFloat, reader: ScrollViewProxy) -> some View {
        PisaDetailScroll(contentWidth: width, maximumTrackedOffset: heroHeight, onOffsetChange: { offset in
            scrollOffset = offset
        }) {
            collectionContent(heroHeight: heroHeight)
        }
        .onChange(of: detail.summary.trackCount) { _, _ in state.updateSelection(in: tracks) }
        .onChange(of: state.query) { _, _ in
            state.updateSelection(in: tracks)
        }
        .onChange(of: state.isSearching) { _, searching in
            withAnimation(animation) {
                reader.scrollTo(searching ? "collection.actions" : "collection.header", anchor: .top)
            }
        }
        .animation(animation, value: state.isSelecting)
        .animation(animation, value: state.isSearching)
        .animation(animation, value: state.order)
    }

    @ViewBuilder
    private func collectionContent(heroHeight: CGFloat) -> some View {
        let visibleTracks = tracks
        if !state.isSearching {
            CollectionDetailHeader(
                summary: detail.summary, artworkHeight: heroHeight, scrollOffset: scrollOffset,
                usesArtworkBackdrop: usesImmersiveHero,
                isCollectible: canTogglePlaylistFavorite, isCollected: isCollected,
                canPlay: !visibleTracks.isEmpty, onPlay: { play(visibleTracks) }, onCollect: toggleCollection
            )
            .id("collection.header")
            .transition(.opacity)
        }

        Section {
            if visibleTracks.isEmpty {
                ContentUnavailableView(
                    state.query.isEmpty ? (detail.summary.syncItemType == "favorite_playlist" && detail.summary.trackCount > 0 ? "音源曲目待接入" : "暂无歌曲") : "未找到歌曲",
                    systemImage: state.query.isEmpty ? "music.note" : "magnifyingglass",
                    description: Text(state.query.isEmpty ? (detail.summary.syncItemType == "favorite_playlist" && detail.summary.trackCount > 0 ? "歌单收藏已同步，音源曲目尚未加载" : "歌单中的歌曲将在这里展示") : "试试其他歌曲名或歌手名")
                )
                .padding(.vertical, 28)
            } else {
                ForEach(visibleTracks) { track in
                    collectionRow(track, queue: visibleTracks)
                }
            }
            if let nextPage, state.query.isEmpty, !state.isSelecting {
                TrackListPagingFooter(page: nextPage)
                    .id(nextPage.offset)
            }
        } header: {
            trackActions(visibleTracks)
                .id("collection.actions")
        }
    }

    private func collectionRow(_ track: TrackSummary, queue: [TrackSummary]) -> some View {
        let actions: [TrackMenuExtraAction] = !isEditablePlaylist ? [] : [
            TrackMenuExtraAction(id: "remove", title: "从歌单移除", symbol: "trash", role: .destructive, action: {
                confirmRemove([track])
            })
        ]
        return CompactTrackRow(track: track, queue: queue, selection: selection(for: track),
            queueTitle: detail.summary.title, excludedPlaylist: excludedPlaylistReference, extraMenuActions: actions)
            .padding(.horizontal, 16)
            .accessibilityIdentifier("collection.track.\(track.id)")
    }

    private func trackActions(_ tracks: [TrackSummary]) -> some View {
        let removal: (([TrackSummary]) -> Void)? = !isEditablePlaylist ? nil : { confirmRemove($0) }
        return CollectionTrackActions(state: $state, tracks: tracks, play: play, enqueue: enqueue, favorite: favorite,
            closeSearch: closeSearch, searchFocused: $searchFocused, remove: removal, excludedPlaylist: excludedPlaylistReference)
    }

    @ToolbarContentBuilder
    private var collectionToolbarActions: some ToolbarContent {
        ToolbarItemGroup(placement: .topBarTrailing) {
            if !isThirdPartyFavorites {
                ShareLink(item: detail.summary.title + "\n" + detail.summary.subtitle) {
                    PisaIcon("square.and.arrow.up")
                }
                .accessibilityLabel("分享歌单")
            }
            Button(action: openSearch) { PisaIcon("magnifyingglass") }
                .accessibilityLabel("歌单内搜索")
            Menu {
                Button { play(tracks) } label: {
                    Label { Text("播放全部") } icon: { PisaIcon.image(for: "play.fill") }
                }
                .disabled(tracks.isEmpty)
                Button { enqueue(tracks) } label: {
                    Label { Text("下一首播放全部") } icon: { PisaIcon.image(for: "text.line.first.and.arrowtriangle.forward") }
                }
                .disabled(tracks.isEmpty)
                Button { postMessage(playback.appendToQueue(tracks).message(target: "播放队列")) } label: {
                    TrackMenuLabel(action: .appendQueue)
                }
                .disabled(tracks.isEmpty)
                Button { openAddTracks(.init(tracks: tracks, excludedPlaylist: excludedPlaylistReference)) } label: {
                    TrackMenuLabel(action: .addToPlaylist)
                }
                .disabled(tracks.isEmpty)
                if isEditablePlaylist {
                    if localPlaylist != nil {
                        Button { managementSheet = .localSongs } label: {
                            Label("添加本地歌曲", systemImage: "plus")
                        }
                    }
                    Button {
                        newTitle = detail.summary.title
                        renamePresented = true
                    } label: { Label("重命名", systemImage: "pencil") }
                    Button { managementSheet = .reorder } label: {
                        Label("调整歌曲顺序", systemImage: "arrow.up.arrow.down")
                    }
                    .disabled(detail.tracks.count < 2)
                }
                if canTogglePlaylistFavorite {
                    Button(action: toggleCollection) {
                        Label { Text(isCollected ? "取消收藏" : "收藏歌单") } icon: {
                            PisaIcon.image(for: isCollected ? "heart.fill" : "heart")
                        }
                    }
                }
            } label: { PisaIcon("ellipsis") }
            .accessibilityLabel("歌单更多操作")
        }
    }

    private func confirmRemove(_ songs: [TrackSummary]) {
        guard isEditablePlaylist, !songs.isEmpty else { return }
        removalDialog = .init(title: "从歌单移除", message: "移除选中的 \(songs.count) 首歌曲？", confirmTitle: "移除", destructive: true) {
            Task {
                await updateLocal {
                    if let localPlaylist, let localPlaylists {
                        try await localPlaylists.removeTracks(songs, from: localPlaylist)
                    } else if isAccountOwnedPlaylist {
                        try await accountLibrary.removeTracks(songs, from: detail.summary.reference)
                    }
                    state.finishSelection()
                }
            }
        }
    }

    private func updateLocal(_ operation: () async throws -> Void) async {
        do { try await operation() }
        catch { postMessage(.init(error.localizedDescription, tone: .error)) }
    }

    private func play(_ tracks: [TrackSummary]) {
        let playable = tracks.filter { playback.canPlay($0) }
        guard let first = playable.first else {
            if !tracks.isEmpty { postMessage(.init("没有可播放的歌曲", tone: .info)) }
            return
        }
        searchFocused = false
        playback.play(first, queue: playable, queueTitle: detail.summary.title)
    }

    private func enqueue(_ tracks: [TrackSummary]) {
        playback.enqueueNext(tracks)
    }

    private func favorite(_ tracks: [TrackSummary]) {
        playback.favoriteAll(tracks)
    }

    private var isCollected: Bool {
        if accountLibrary.isActive {
            return accountLibrary.isPlaylistCollected(detail.summary)
        }
        return favorites.contains(detail.summary)
    }

    private func toggleCollection() {
        if accountLibrary.isActive {
            guard AccountLibraryStore.normalizedPlaylistSyncKey(for: detail.summary) != nil else { return }
            let targetEnabled = !isCollected
            Task {
                do {
                    try await accountLibrary.setPlaylistFavorite(detail.summary, enabled: targetEnabled)
                    postMessage(.init(targetEnabled ? "已收藏歌单" : "已取消收藏", tone: .success))
                } catch { postMessage(.init(error.localizedDescription, tone: .error)) }
            }
            return
        }
        withAnimation(animation) { favorites.toggle(detail.summary) }
    }

    private func openSearch() {
        if state.isSearching {
            searchFocused = true
        } else {
            withAnimation(animation) {
                state.finishSelection()
                state.isSearching = true
            }
        }
    }

    private func closeSearch() {
        searchFocused = false
        withAnimation(animation) {
            state.finishSelection()
            state.isSearching = false
            state.query = ""
        }
    }

    private func selection(for track: TrackSummary) -> Binding<Bool>? {
        guard state.isSelecting else { return nil }
        return Binding(
            get: { state.selectedIDs.contains(track.id) },
            set: { state.setSelected($0, id: track.id) }
        )
    }
}

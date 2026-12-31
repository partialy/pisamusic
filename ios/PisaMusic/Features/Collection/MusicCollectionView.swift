import SwiftUI

struct MusicCollectionView: View {
    let detail: MusicCollectionDetail
    var onClose: (() -> Void)? = nil
    @Environment(PlaybackStore.self) private var playback
    @Environment(CollectionFavoritesStore.self) private var favorites
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dockScrollMargin) private var dockScrollMargin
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
            let immersiveChrome = usesImmersiveHero && !state.isSearching && scrollOffset < max(0, heroHeight - 12)
            let titleWidth = sizeClass == .regular
                ? min(160, max(76, (geometry.size.width - 530) / 2))
                : min(180, max(72, geometry.size.width - 220))
            let chromeForeground = immersiveChrome || colorScheme == .dark
                ? Color.white.opacity(0.96) : Color.black.opacity(0.92)

            ScrollViewReader { reader in
                collectionScroll(width: width, heroHeight: heroHeight, reader: reader)
                    .background(alignment: .top) {
                        if usesImmersiveHero && !state.isSearching {
                            immersiveBackdrop(totalHeight: totalHeroHeight, viewportHeight: geometry.size.height)
                        }
                    }
                    .scrollEdgeEffectHidden(true, for: .top)
                    .toolbar {
                        collectionToolbar(heroHeight: heroHeight, titleWidth: titleWidth, foreground: chromeForeground, reader: reader)
                    }
                    .toolbarBackground(immersiveChrome ? Color.clear : PisaTheme.canvas, for: .navigationBar)
                    .toolbarBackgroundVisibility(immersiveChrome ? .hidden : .visible, for: .navigationBar)
                    .toolbarColorScheme(immersiveChrome ? .dark : colorScheme, for: .navigationBar)
                    .tint(chromeForeground)
            }
        }
        .background(PisaTheme.canvas)
        .foregroundStyle(PisaTheme.text)
        .navigationTitle("")
        .navigationBarTitleDisplayMode(.inline)
    }

    private func immersiveBackdrop(totalHeight: CGFloat, viewportHeight: CGFloat) -> some View {
        // 背景独立扩展到完整顶端，滚动列表仍保留导航安全区，吸顶操作栏因此不会被遮挡。
        GeometryReader { full in
            CollectionHeroArtwork(
                artwork: detail.summary.artwork, height: totalHeight,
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
        ScrollView {
            collectionContent(heroHeight: heroHeight)
                .frame(width: width)
                .frame(maxWidth: .infinity)
                .padding(.bottom, 12)
        }
        .onScrollGeometryChange(for: CGFloat.self) { scroll in
            min(heroHeight, max(0, scroll.contentOffset.y + scroll.contentInsets.top))
        } action: { _, value in
            scrollOffset = value
        }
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
        .scrollDismissesKeyboard(.interactively)
        .contentMargins(.bottom, dockScrollMargin, for: .scrollContent)
        .scrollEdgeEffectStyle(.soft, for: .bottom)
    }

    private func collectionContent(heroHeight: CGFloat) -> some View {
        let visibleTracks = tracks
        return LazyVStack(spacing: 0, pinnedViews: [.sectionHeaders]) {
            if !state.isSearching {
                CollectionDetailHeader(
                    summary: detail.summary, artworkHeight: heroHeight, scrollOffset: scrollOffset,
                    usesArtworkBackdrop: usesImmersiveHero,
                    isCollectible: isPlaylist, isCollected: favorites.contains(detail.summary),
                    canPlay: !visibleTracks.isEmpty, onPlay: { play(visibleTracks) }, onCollect: toggleCollection
                )
                .id("collection.header")
                .transition(.opacity)
            }

            Section {
                if visibleTracks.isEmpty {
                    ContentUnavailableView(
                        state.query.isEmpty ? "暂无歌曲" : "未找到歌曲",
                        systemImage: state.query.isEmpty ? "music.note" : "magnifyingglass",
                        description: Text(state.query.isEmpty ? "歌单中的歌曲将在这里展示" : "试试其他歌曲名或歌手名")
                    )
                    .padding(.vertical, 28)
                } else {
                    ForEach(visibleTracks) { track in
                        CompactTrackRow(track: track, queue: visibleTracks, selection: selection(for: track), queueTitle: detail.summary.title)
                            .padding(.horizontal, 16)
                            .accessibilityIdentifier("collection.track.\(track.id)")
                    }
                }
            } header: {
                CollectionTrackActions(
                    state: $state, tracks: visibleTracks,
                    play: play, enqueue: enqueue, favorite: favorite,
                    closeSearch: closeSearch, searchFocused: $searchFocused
                )
                .id("collection.actions")
            }
        }
    }

    @ToolbarContentBuilder
    private func collectionToolbar(heroHeight: CGFloat, titleWidth: CGFloat, foreground: Color, reader: ScrollViewProxy) -> some ToolbarContent {
        let titleOpacity = state.isSearching ? 1 : Double(min(1, max(0, (scrollOffset - heroHeight + 88) / 64)))
        if let onClose {
            ToolbarItem(placement: .topBarLeading) {
                Button {
                    searchFocused = false
                    onClose()
                } label: {
                    PisaIcon("chevron.left", size: 22)
                }
                .accessibilityLabel("返回")
                .accessibilityIdentifier("collection.drawer.back")
            }
        }
        ToolbarItem(placement: .topBarLeading) {
            Button {
                withAnimation(animation) {
                    reader.scrollTo(state.isSearching ? "collection.actions" : "collection.header", anchor: .top)
                }
            } label: {
                Text(detail.summary.title)
                    .font(.headline)
                    .foregroundStyle(foreground)
                    .lineLimit(1)
                    .frame(maxWidth: titleWidth, alignment: .leading)
                    .fixedSize(horizontal: true, vertical: false)
                    .opacity(titleOpacity)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("回到歌单顶部")
            .accessibilityValue(detail.summary.title)
            .accessibilityHidden(titleOpacity < 0.5)
            .allowsHitTesting(titleOpacity >= 0.5)
        }
        .sharedBackgroundVisibility(.hidden)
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
                if isPlaylist {
                    Button(action: toggleCollection) {
                        Label { Text(favorites.contains(detail.summary) ? "取消收藏" : "收藏歌单") } icon: {
                            PisaIcon.image(for: favorites.contains(detail.summary) ? "heart.fill" : "heart")
                        }
                    }
                }
            } label: { PisaIcon("ellipsis") }
            .accessibilityLabel("歌单更多操作")
        }
    }

    private func play(_ tracks: [TrackSummary]) {
        guard let first = tracks.first else { return }
        searchFocused = false
        playback.play(first, queue: tracks, queueTitle: detail.summary.title)
    }

    private func enqueue(_ tracks: [TrackSummary]) {
        // 逐首插入下一曲时采用逆序，保证队列与当前显示顺序一致。
        if playback.currentTrack == nil, let first = tracks.first {
            playback.enqueueNext(first)
            for track in tracks.dropFirst().reversed() { playback.enqueueNext(track) }
        } else {
            for track in tracks.reversed() { playback.enqueueNext(track) }
        }
    }

    private func favorite(_ tracks: [TrackSummary]) {
        for track in tracks where !playback.isFavorite(track) { playback.toggleFavorite(track) }
    }

    private func toggleCollection() {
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

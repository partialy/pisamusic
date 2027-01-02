import SwiftUI

/// 本地全部、分组详情及云盘共用曲目列表和吸顶操作栏。
struct LocalMusicSongs<Header: View>: View {
    let songs: [TrackSummary]
    let queueTitle: String
    let source: MusicSourceBadgeIdentity
    @Binding var state: CollectionDetailState
    @Binding var scrollOffset: CGFloat
    let onRemove: ([TrackSummary]) -> Void
    @ViewBuilder var header: () -> Header

    @Environment(PlaybackStore.self) private var playback
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @FocusState private var searchFocused: Bool
    @State private var dialog: PisaDialog?

    private var tracks: [TrackSummary] {
        state.visibleTracks(in: songs).map { song in
            let label = source.label(compact: true)
            guard song.sourceTag != label else { return song }
            var track = song
            track.sourceTag = label
            return track
        }
    }

    var body: some View {
        let visibleTracks = tracks
        ScrollViewReader { reader in
            PisaDetailScroll(onOffsetChange: { scrollOffset = $0 }) {
                header()
                Section {
                    if visibleTracks.isEmpty {
                        ContentUnavailableView(
                            state.query.isEmpty ? "暂无歌曲" : "未找到歌曲",
                            systemImage: state.query.isEmpty ? "music.note" : "magnifyingglass",
                            description: Text(state.query.isEmpty ? "歌曲将在这里展示" : "试试其他搜索关键词")
                        )
                        .padding(.vertical, 32)
                    } else {
                        ForEach(visibleTracks) { track in
                            CompactTrackRow(
                                track: track,
                                queue: visibleTracks,
                                selection: selection(for: track),
                                queueTitle: queueTitle,
                                librarySource: source,
                                extraMenuActions: [
                                    TrackMenuExtraAction(
                                        id: "remove",
                                        title: "从曲库移除",
                                        symbol: "trash",
                                        role: .destructive
                                    ) {
                                        confirmRemoval([track])
                                    }
                                ]
                            )
                                .padding(.horizontal, 16)
                                .accessibilityIdentifier("local.track.\(track.id)")
                        }
                    }
                } header: {
                    CollectionTrackActions(
                        state: $state, tracks: visibleTracks,
                        play: play, enqueue: enqueue, favorite: favorite,
                        closeSearch: closeSearch, searchFocused: $searchFocused,
                        libraryStyle: true, remove: confirmRemoval
                    )
                    .id("local.actions")
                }
            }
            .onChange(of: state.query) { _, _ in
                state.updateSelection(in: visibleTracks)
            }
            .onChange(of: state.isSearching) { _, searching in
                if searching {
                    withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.25)) {
                        reader.scrollTo("local.actions", anchor: .top)
                    }
                }
            }
            .onChange(of: songs.map(\.id)) { _, _ in state.updateSelection(in: visibleTracks) }
        }
        .pisaDialog($dialog)
        .animation(reduceMotion ? nil : .snappy(duration: 0.25), value: state.isSelecting)
        .animation(reduceMotion ? nil : .snappy(duration: 0.25), value: state.isSearching)
    }

    private func selection(for track: TrackSummary) -> Binding<Bool>? {
        guard state.isSelecting else { return nil }
        return Binding(get: { state.selectedIDs.contains(track.id) }, set: { state.setSelected($0, id: track.id) })
    }

    private func play(_ tracks: [TrackSummary]) {
        guard let first = tracks.first else { return }
        searchFocused = false
        playback.play(first, queue: tracks, queueTitle: queueTitle)
    }

    private func enqueue(_ tracks: [TrackSummary]) {
        playback.enqueueNext(tracks)
    }

    private func favorite(_ tracks: [TrackSummary]) {
        playback.favoriteAll(tracks)
    }

    private func closeSearch() {
        searchFocused = false
        state.query = ""
        state.isSearching = false
        state.finishSelection()
    }

    private func confirmRemoval(_ songs: [TrackSummary]) {
        let message: String
        let suffix = source.source == .local ? "本地原始文件将保留。" : ""
        if songs.count == 1, let first = songs.first {
            message = "从曲库移除「\(first.title)」？" + suffix
        } else {
            message = "从曲库移除选中的 \(songs.count) 首歌曲？" + suffix
        }
        dialog = PisaDialog(title: "移除歌曲", message: message,
                            confirmTitle: "移除", destructive: true) {
            onRemove(songs)
            state.finishSelection()
        }
    }
}

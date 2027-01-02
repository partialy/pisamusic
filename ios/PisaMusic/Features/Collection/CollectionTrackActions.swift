import SwiftUI

struct CollectionTrackActions: View {
    @Binding var state: CollectionDetailState
    let tracks: [TrackSummary]
    let play: ([TrackSummary]) -> Void
    let enqueue: ([TrackSummary]) -> Void
    let favorite: ([TrackSummary]) -> Void
    let closeSearch: () -> Void
    @FocusState.Binding var searchFocused: Bool
    var libraryStyle = false
    var remove: (([TrackSummary]) -> Void)? = nil
    var excludedPlaylist: MusicCollectionReference? = nil
    @Environment(PlaybackStore.self) private var playback
    @Environment(AccountSessionStore.self) private var accountSession
    @Environment(\.openAddTracks) private var openAddTracks
    @Environment(\.openDownload) private var openDownload
    @Environment(\.postMessage) private var postMessage
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var selected: [TrackSummary] { state.selectedTracks(in: tracks) }

    var body: some View {
        VStack(spacing: 4) {
            if state.isSearching && !libraryStyle {
                searchField
                    .transition(.move(edge: .top).combined(with: .opacity))
            }
            if state.isSelecting {
                selectionBar
            } else {
                normalBar
            }
            if state.isSearching && libraryStyle {
                searchField
                    .transition(.move(edge: .top).combined(with: .opacity))
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 4)
        .background(PisaTheme.canvas)
        .overlay(alignment: .bottom) {
            if !libraryStyle {
                Rectangle().fill(PisaTheme.secondary.opacity(0.07)).frame(height: 0.5)
            }
        }
    }

    private var searchField: some View {
        HStack(spacing: 8) {
            HStack(spacing: 8) {
                PisaIcon("magnifyingglass", size: 20)
                    .foregroundStyle(PisaTheme.secondary)
                TextField(libraryStyle ? "搜索歌曲、歌手或专辑" : "搜索歌单内歌曲", text: $state.query)
                    .focused($searchFocused)
                    .task { searchFocused = true }
                    .font(.subheadline)
                    .submitLabel(.search)
                    .onSubmit { searchFocused = false }
                    .accessibilityIdentifier(libraryStyle ? "local.search" : "collection.search")
                if !state.query.isEmpty {
                    Button { state.query = "" } label: {
                        PisaIcon("xmark.circle.fill", size: 22)
                            .foregroundStyle(PisaTheme.secondary)
                    }
                    .accessibilityLabel("清除搜索")
                }
            }
            .padding(.horizontal, 10)
            .frame(minHeight: 42)
            .background(PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 12))
            Button("取消", action: closeSearch)
                .font(.subheadline)
                .frame(minHeight: 44)
                .tint(PisaTheme.brand)
        }
    }

    private var normalBar: some View {
        HStack(spacing: 8) {
            Button { play(tracks) } label: {
                HStack(spacing: 5) {
                    PisaIcon("play.fill", size: 22)
                        .foregroundStyle(PisaTheme.brand)
                        .frame(width: 36, height: 36)
                        .background {
                            Circle().fill(LinearGradient(
                                colors: [PisaTheme.adaptive(0xE0F0FF, 0x263C53), PisaTheme.adaptive(0xF9FCFF, 0x1F2A38)],
                                startPoint: .top, endPoint: .bottom
                            ))
                        }
                        .frame(width: 44, height: 44)
                    if libraryStyle {
                        Text("播放全部").font(.subheadline.weight(.semibold))
                            .foregroundStyle(PisaTheme.text)
                            .lineLimit(1)
                    }
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(PressScaleButtonStyle())
            .accessibilityLabel("播放全部歌曲")
            .disabled(tracks.isEmpty)
            Text(libraryStyle ? "(\(tracks.count))" : "\(tracks.count) 首歌曲")
                .font(libraryStyle ? .caption : .subheadline)
                .foregroundStyle(PisaTheme.secondary)
                .lineLimit(1)
            Spacer(minLength: 0)
            if libraryStyle {
                Button {
                    withAnimation(reduceMotion ? nil : .snappy(duration: 0.25)) {
                        state.isSearching.toggle()
                        if !state.isSearching { closeSearch() }
                    }
                } label: {
                    PisaIcon("magnifyingglass", size: 24)
                        .foregroundStyle(state.isSearching ? PisaTheme.brand : PisaTheme.secondary)
                        .frame(width: 40, height: 44)
                }
                .buttonStyle(PressScaleButtonStyle())
                .accessibilityLabel("搜索歌曲")
            }
            Menu {
                Picker("排序", selection: $state.order) {
                    ForEach(CollectionTrackOrder.allCases) { order in
                        Text(order.rawValue).tag(order)
                    }
                }
            } label: {
                PisaIcon("arrow.up.arrow.down", size: 24)
                    .foregroundStyle(state.order == .original ? PisaTheme.secondary : PisaTheme.brand)
                    .frame(width: 44, height: 44)
            }
            .accessibilityLabel("排序")
            .accessibilityValue(state.order.rawValue)
            Button {
                withAnimation(reduceMotion ? nil : .snappy(duration: 0.25)) {
                    state.isSelecting = true
                }
            } label: {
                PisaIcon("checklist", size: 24)
                    .foregroundStyle(PisaTheme.secondary)
                    .frame(width: 44, height: 44)
            }
            .buttonStyle(PressScaleButtonStyle())
            .accessibilityLabel("批量选择")
            .disabled(tracks.isEmpty)
        }
    }

    private var selectionBar: some View {
        HStack(spacing: 8) {
            Button(selected.count == tracks.count && !tracks.isEmpty ? "取消全选" : "全选") {
                state.toggleAll(in: tracks)
            }
            .disabled(tracks.isEmpty)
            .frame(minHeight: 44)
            Text("已选 \(selected.count) 首")
                .font(.caption)
                .foregroundStyle(PisaTheme.secondary)
                .lineLimit(1)
            Spacer(minLength: 0)
            Menu {
                Button { perform(play) } label: {
                    Label { Text("播放选中") } icon: { PisaIcon.image(for: "play.fill") }
                }
                Button { perform(enqueue) } label: {
                    Label { Text("下一首播放") } icon: { PisaIcon.image(for: "text.line.first.and.arrowtriangle.forward") }
                }
                Button {
                    perform { postMessage(playback.appendToQueue($0).message(target: "播放队列")) }
                } label: { TrackMenuLabel(action: .appendQueue) }
                Button {
                    perform { openAddTracks(.init(tracks: $0, excludedPlaylist: excludedPlaylist)) }
                } label: { TrackMenuLabel(action: .addToPlaylist) }
                Button { perform(favorite) } label: {
                    Label { Text("收藏选中") } icon: { PisaIcon.image(for: "heart") }
                }
                Button {
                    perform { openDownload($0) }
                } label: {
                    Label { Text("下载选中") } icon: { PisaIcon.image(for: "arrow.down.circle") }
                        .foregroundStyle(accountSession.hasRealSession ? PisaTheme.text : PisaTheme.tertiary)
                }
                if let remove {
                    Button(role: .destructive) { remove(selected) } label: {
                        Label { Text("移除选中") } icon: { PisaIcon.image(for: "trash") }
                    }
                }
            } label: {
                PisaIcon("ellipsis", size: 24)
                    .frame(width: 44, height: 44)
            }
            .accessibilityLabel("批量操作")
            .disabled(selected.isEmpty)
            Button("完成") {
                withAnimation(reduceMotion ? nil : .snappy(duration: 0.25)) { state.finishSelection() }
            }
            .frame(minHeight: 44)
        }
        .font(.subheadline)
        .tint(PisaTheme.brand)
    }

    private func perform(_ action: ([TrackSummary]) -> Void) {
        action(selected)
        withAnimation(reduceMotion ? nil : .snappy(duration: 0.25)) { state.finishSelection() }
    }
}

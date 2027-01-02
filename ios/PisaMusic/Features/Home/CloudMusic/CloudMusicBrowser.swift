import SwiftUI

/// 公开云盘曲库。按服务端关键字搜索并使用原始偏移分页。
struct CloudMusicBrowser: View {
    let repository: CloudMusicRepository
    let onClose: (() -> Void)?
    @State private var page = CatalogResource<CatalogTrackPage>()
    @State private var query = ""
    @State private var loadedQuery: String?
    @State private var offset: CGFloat = 0
    @FocusState private var searchFocused: Bool

    private var keyword: String { query.trimmingCharacters(in: .whitespacesAndNewlines) }

    var body: some View {
        let term = keyword
        PisaDetailScroll(maximumTrackedOffset: 88, onOffsetChange: { offset = $0 }) {
            searchField
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
            if loadedQuery == term, let value = page.value {
                results(value, keyword: term)
            } else {
                CatalogLoadFeedback(title: "云盘歌曲", failed: loadedQuery == term && page.failed) {
                    await load(term, force: true)
                }
            }
        }
        .background(PisaTheme.canvas)
        .scrollDismissesKeyboard(.interactively)
        .pisaDetailNavigation(title: "搜索云盘", chrome: .scrolling(offset: offset), onClose: onClose)
        .task(id: term) {
            page.invalidate()
            loadedQuery = nil
            if !term.isEmpty {
                do { try await Task.sleep(for: .milliseconds(260)) } catch { return }
            }
            guard !Task.isCancelled, keyword == term else { return }
            await load(term)
        }
        .refreshable { await load(term, force: true) }
    }

    private var searchField: some View {
        HStack(spacing: 10) {
            PisaIcon("magnifyingglass", size: 19).foregroundStyle(PisaTheme.secondary)
            TextField("搜索歌曲、歌手或专辑", text: $query)
                .focused($searchFocused)
                .autocorrectionDisabled()
                .submitLabel(.search)
                .onSubmit { searchFocused = false }
            if !query.isEmpty {
                Button {
                    query = ""
                } label: {
                    PisaIcon("xmark.circle.fill", size: 19)
                }
                .buttonStyle(.plain)
                .padding(.trailing, 4)
                .accessibilityLabel("清除搜索")
            }
        }
        .padding(.horizontal, 12)
        .frame(minHeight: 44)
        .background(PisaTheme.mutedSurface, in: Capsule())
        .accessibilityIdentifier("cloud.search")
    }

    @ViewBuilder private func results(_ value: CatalogTrackPage, keyword: String) -> some View {
        if let total = value.total, total > 0 {
            Text("\(total.formatted()) 首").font(.caption).foregroundStyle(PisaTheme.secondary).padding(.horizontal, 16)
        }
        if value.tracks.isEmpty, value.nextOffset == nil {
            ContentUnavailableView(keyword.isEmpty ? "暂无云端歌曲" : "未找到歌曲", systemImage: keyword.isEmpty ? "icloud" : "magnifyingglass")
        }
        ForEach(value.tracks) { track in
            CompactTrackRow(track: track, queue: value.tracks, queueTitle: "云盘音乐")
                .padding(.horizontal, 16)
        }
        if let next = value.nextOffset {
            TrackListPagingFooter(page: .init(offset: next, isLoading: page.isLoading, failed: page.failed) {
                guard loadedQuery == keyword, self.keyword == keyword else { return }
                await page.loadNext { try await repository.search(keyword: keyword, offset: $0) }
            })
            .id(next)
        }
    }

    private func load(_ term: String, force: Bool = false) async {
        guard term == keyword else { return }
        loadedQuery = term
        await page.load(force: force) { try await repository.search(keyword: term) }
    }
}

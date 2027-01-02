import SwiftUI

struct SearchResultsView: View {
    let results: MusicSearchResults
    let scope: SearchScope
    var nextPage: TrackListNextPage? = nil

    var body: some View {
        LazyVStack(spacing: 0) {
            switch scope {
            case .tracks:
                if results.tracks.isEmpty {
                    noResults
                } else {
                    ForEach(results.tracks) { track in
                        CompactTrackRow(track: track, queue: results.tracks, queueTitle: "搜索结果")
                            .accessibilityIdentifier("search.track.\(track.id)")
                    }
                }
            case .artists:
                collectionRows(results.artists)
            case .playlists:
                collectionRows(results.playlists)
            }
            if let nextPage {
                TrackListPagingFooter(page: nextPage).id(nextPage.offset)
            }
        }
    }

    private var noResults: some View {
        ContentUnavailableView {
            Label { Text("未找到相关内容") } icon: { PisaIcon("magnifyingglass", size: 42) }
        } description: {
            Text("试试其他歌曲、歌手或歌单名称")
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 24)
    }

    @ViewBuilder
    private func collectionRows(_ rows: [MusicCollectionSummary]) -> some View {
        if rows.isEmpty {
            noResults
        } else {
            ForEach(rows) { item in
                CollectionRow(collection: item)
                    .padding(.vertical, 2)
            }
        }
    }
}

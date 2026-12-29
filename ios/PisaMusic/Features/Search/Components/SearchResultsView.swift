import SwiftUI

struct SearchResultsView: View {
    let results: MusicSearchResults
    @Binding var scope: SearchScope

    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            Picker("搜索分类", selection: $scope) {
                ForEach(SearchScope.allCases) { item in
                    Text(item.rawValue).tag(item)
                }
            }
            .pickerStyle(.segmented)

            switch scope {
            case .all:
                if results.isEmpty {
                    noResults
                } else {
                    if !results.tracks.isEmpty { trackSection(limit: 4) }
                    if !results.artists.isEmpty { collectionSection("歌手", rows: results.artists, limit: 3) }
                    if !results.albums.isEmpty { collectionSection("专辑", rows: results.albums, limit: 3) }
                    if !results.playlists.isEmpty { collectionSection("歌单", rows: results.playlists, limit: 3) }
                }
            case .tracks:
                if results.tracks.isEmpty { noResults } else { trackSection() }
            case .artists:
                collectionSection("歌手", rows: results.artists)
            case .albums:
                collectionSection("专辑", rows: results.albums)
            case .playlists:
                collectionSection("歌单", rows: results.playlists)
            }
        }
    }

    private var noResults: some View {
        ContentUnavailableView("未找到相关内容", systemImage: "magnifyingglass", description: Text("试试其他歌曲、歌手或歌单名称"))
            .frame(maxWidth: .infinity)
            .padding(.vertical, 24)
    }

    private func trackSection(limit: Int = .max) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            DashboardSectionHeader(title: "歌曲", tone: .rose)
            ForEach(Array(results.tracks.prefix(limit))) { track in
                TrackRow(track: track, queue: results.tracks)
            }
        }
    }

    @ViewBuilder
    private func collectionSection(_ title: String, rows: [MusicCollectionSummary], limit: Int = .max) -> some View {
        if rows.isEmpty {
            noResults
        } else {
            VStack(alignment: .leading, spacing: 8) {
                DashboardSectionHeader(title: title, tone: .violet)
                ForEach(Array(rows.prefix(limit))) { item in
                    CollectionRow(collection: item)
                }
            }
        }
    }
}

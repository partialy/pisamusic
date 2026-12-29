import Foundation

enum CollectionTrackOrder: String, CaseIterable, Identifiable {
    case original = "默认顺序"
    case title = "歌曲名称"
    case artist = "歌手名称"

    var id: Self { self }
}

struct CollectionDetailState {
    var query = ""
    var order = CollectionTrackOrder.original
    var isSearching = false
    var isSelecting = false
    private(set) var selectedIDs: Set<String> = []

    func visibleTracks(in tracks: [TrackSummary]) -> [TrackSummary] {
        let term = query.trimmingCharacters(in: .whitespacesAndNewlines)
        let matches = term.isEmpty ? tracks : tracks.filter {
            $0.title.localizedCaseInsensitiveContains(term) ||
            $0.artist.localizedCaseInsensitiveContains(term) ||
            $0.album.localizedCaseInsensitiveContains(term)
        }
        switch order {
        case .original: return matches
        case .title: return matches.sorted { $0.title.localizedStandardCompare($1.title) == .orderedAscending }
        case .artist: return matches.sorted { $0.artist.localizedStandardCompare($1.artist) == .orderedAscending }
        }
    }

    func selectedTracks(in tracks: [TrackSummary]) -> [TrackSummary] {
        tracks.filter { selectedIDs.contains($0.id) }
    }

    mutating func setSelected(_ selected: Bool, id: String) {
        if selected { selectedIDs.insert(id) }
        else { selectedIDs.remove(id) }
    }

    mutating func toggleAll(in tracks: [TrackSummary]) {
        let ids = Set(tracks.map(\.id))
        if selectedIDs == ids { selectedIDs.removeAll() }
        else { selectedIDs = ids }
    }

    mutating func finishSelection() {
        isSelecting = false
        selectedIDs.removeAll()
    }

    mutating func updateSelection(in tracks: [TrackSummary]) {
        guard isSelecting else { return }
        selectedIDs.formIntersection(tracks.map(\.id))
    }
}

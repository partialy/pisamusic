import SwiftUI

struct LocalPlaylistOrderSheet: View {
    let save: ([TrackSummary]) async throws -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var tracks: [TrackSummary]
    @State private var isSaving = false
    @State private var error: String?

    init(tracks: [TrackSummary], save: @escaping ([TrackSummary]) async throws -> Void) {
        _tracks = State(initialValue: tracks)
        self.save = save
    }

    var body: some View {
        VStack(spacing: 0) {
            PisaModalHeader(title: "调整歌曲顺序", onBack: { dismiss() }) {
                Button("保存") {
                    let order = tracks
                    isSaving = true
                    Task {
                        defer { isSaving = false }
                        do { try await save(order); dismiss() }
                        catch { self.error = error.localizedDescription }
                    }
                }
                .disabled(isSaving)
            }
            if let error { PisaMessageText(message: .init(error, tone: .error)).padding(.horizontal, 18) }
            List {
                ForEach(tracks, id: \.collectionKey) { track in
                    VStack(alignment: .leading) {
                        Text(track.title)
                        Text(track.artist).font(.caption).foregroundStyle(.secondary)
                    }
                }
                .onMove { tracks.move(fromOffsets: $0, toOffset: $1) }
            }
            .environment(\.editMode, .constant(.active))
            .listStyle(.plain)
        }
        .background(PisaTheme.canvas)
        .disabled(isSaving)
        .interactiveDismissDisabled(isSaving)
    }
}

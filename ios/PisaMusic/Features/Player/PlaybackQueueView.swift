import SwiftUI

struct PlaybackQueueView: View {
    @Environment(PlaybackStore.self) private var playback
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Group {
                if playback.queue.isEmpty {
                    ContentUnavailableView("播放队列为空", systemImage: "music.note.list")
                } else {
                    List(playback.queue) { track in
                        TrackRow(track: track, queue: playback.queue)
                    }
                    .listStyle(.plain)
                }
            }
            .navigationTitle("播放队列")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
        .presentationDetents([.medium, .large])
    }
}

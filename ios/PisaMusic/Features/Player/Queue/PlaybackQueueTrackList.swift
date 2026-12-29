import SwiftUI
import UIKit

private struct QueueTrackItem: Identifiable {
    struct ID: Hashable {
        let trackID: String
        let occurrence: Int
    }

    let id: ID
    let index: Int
    let track: TrackSummary

    static func items(from tracks: [TrackSummary]) -> [Self] {
        var occurrences: [String: Int] = [:]
        return tracks.enumerated().map { index, track in
            let count = occurrences[track.id, default: 0]
            occurrences[track.id] = count + 1
            return Self(id: ID(trackID: track.id, occurrence: count), index: index, track: track)
        }
    }
}

/// 系统列表原生重排控件常驻，点击歌曲立即播放并保留当前队列。
struct PlaybackQueueTrackList: View {
    @Environment(PlaybackStore.self) private var playback
    @State private var positionedQueueID: UUID?

    var body: some View {
        let items = QueueTrackItem.items(from: playback.queue)
        if items.isEmpty {
            ContentUnavailableView("播放队列为空", systemImage: "music.note.list")
        } else {
            ScrollViewReader { reader in
                List {
                    ForEach(items) { item in
                        trackRow(item)
                            .id(item.id)
                            .listRowInsets(EdgeInsets(top: 4, leading: 0, bottom: 4, trailing: 0))
                            .listRowBackground(Color.clear)
                            .listRowSeparatorTint(.white.opacity(0.15))
                    }
                    .onMove { playback.moveQueueTracks(from: $0, to: $1) }
                }
                .listStyle(.plain)
                .scrollContentBackground(.hidden)
                .environment(\.editMode, .constant(.active))
                .scrollIndicators(.hidden)
                .accessibilityIdentifier("player.queue.list")
                .task(id: playback.queueID) {
                    await Task.yield()
                    positionCurrent(in: items, reader: reader)
                }
                .onScrollGeometryChange(for: Bool.self) {
                    $0.containerSize.height > 0 && $0.contentSize.height > $0.containerSize.height
                } action: { _, scrollable in
                    guard scrollable, positionedQueueID != playback.queueID else { return }
                    positionedQueueID = playback.queueID
                    Task { @MainActor in
                        await Task.yield()
                        positionCurrent(in: items, reader: reader)
                    }
                }
            }
        }
    }

    private func positionCurrent(in items: [QueueTrackItem], reader: ScrollViewProxy) {
        guard let current = items.first(where: { $0.index == playback.currentIndex }) else { return }
        reader.scrollTo(current.id, anchor: .center)
    }

    private func trackRow(_ item: QueueTrackItem) -> some View {
        let isCurrent = item.index == playback.currentIndex
        return Button {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            playback.selectTrack(at: item.index)
        } label: {
            HStack(spacing: 11) {
                MusicArtworkView(asset: item.track.artwork, cornerRadius: 8)
                    .frame(width: 46, height: 46)
                    .overlay {
                        if isCurrent {
                            RoundedRectangle(cornerRadius: 8).fill(.black.opacity(0.38))
                            PisaIcon(playback.isPlaying ? "waveform" : "pause.fill", size: 22)
                                .foregroundStyle(.white)
                        }
                    }
                VStack(alignment: .leading, spacing: 4) {
                    Text(item.track.title)
                        .font(.subheadline.weight(isCurrent ? .bold : .medium))
                        .foregroundStyle(.white)
                        .lineLimit(1)
                    Text(item.track.artist)
                        .font(.caption)
                        .foregroundStyle(.white.opacity(0.64))
                        .lineLimit(1)
                }
                Spacer(minLength: 4)
            }
            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isCurrent ? .isSelected : [])
        .accessibilityValue(isCurrent ? (playback.isPlaying ? "正在播放" : "已暂停") : "")
    }
}

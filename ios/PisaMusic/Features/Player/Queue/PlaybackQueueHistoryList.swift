import SwiftUI

/// 历史条目先可展开曲目预览，再可一键恢复整个队列。
struct PlaybackQueueHistoryList: View {
    @Environment(PlaybackStore.self) private var playback
    @State private var expandedID: UUID?
    let onRestore: (PlaybackQueueHistoryEntry) -> Void

    var body: some View {
        if playback.queueHistory.isEmpty {
            ContentUnavailableView("暂无历史队列", systemImage: "clock.arrow.circlepath",
                                   description: Text("切换播放队列后，之前的队列将在这里展示"))
        } else {
            ScrollView {
                LazyVStack(spacing: 0) {
                    ForEach(playback.queueHistory) { entry in
                        historyRow(entry)
                        if expandedID == entry.id {
                            trackPreview(entry)
                                .transition(.opacity)
                        }
                        Divider()
                            .overlay(.white.opacity(0.08))
                            .padding(.leading, 58)
                    }
                }
            }
            .scrollIndicators(.hidden)
        }
    }

    private func historyRow(_ entry: PlaybackQueueHistoryEntry) -> some View {
        HStack(spacing: 6) {
            Button {
                withAnimation(.snappy(duration: 0.24)) {
                    expandedID = expandedID == entry.id ? nil : entry.id
                }
            } label: {
                HStack(spacing: 11) {
                    MusicArtworkView(asset: entry.tracks.first?.artwork ?? "DefaultPlaylistCover", cornerRadius: 9, remoteURL: entry.tracks.first?.remoteArtworkURL, reference: entry.tracks.first?.artworkReference)
                        .frame(width: 48, height: 48)
                    VStack(alignment: .leading, spacing: 4) {
                        Text(entry.title)
                            .font(.subheadline.bold())
                            .foregroundStyle(.white)
                            .lineLimit(1)
                        Text("\(entry.tracks.count) 首 · \(entry.updatedAt.formatted(.dateTime.month().day().hour().minute().locale(Locale(identifier: "zh_CN"))))")
                            .font(.caption)
                            .foregroundStyle(.white.opacity(0.65))
                            .lineLimit(1)
                        Text("上次播放 · \(entry.currentTrack.title)")
                            .font(.caption2)
                            .foregroundStyle(.white.opacity(0.52))
                            .lineLimit(1)
                    }
                    Spacer(minLength: 4)
                    PisaIcon(expandedID == entry.id ? "chevron.down" : "chevron.right", size: 16)
                        .foregroundStyle(.white.opacity(0.45))
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            Button { onRestore(entry) } label: {
                PlayerPlayPauseIcon(isPlaying: false, size: 28)
                    .foregroundStyle(.white)
                    .frame(width: 44, height: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(PressScaleButtonStyle(pressedScale: 0.92))
            .accessibilityLabel("恢复\(entry.title)")
        }
        .padding(.vertical, 10)
    }

    private func trackPreview(_ entry: PlaybackQueueHistoryEntry) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            ForEach(Array(entry.tracks.enumerated()), id: \.offset) { index, track in
                HStack(spacing: 10) {
                    Text("\(index + 1)")
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.white.opacity(0.48))
                        .frame(width: 22, alignment: .trailing)
                    Text(track.title)
                        .font(.caption.weight(index == entry.currentIndex ? .bold : .regular))
                        .foregroundStyle(.white.opacity(0.87))
                        .lineLimit(1)
                    Spacer()
                    if index == entry.currentIndex {
                        Text("上次播放")
                            .font(.caption2)
                            .foregroundStyle(.white.opacity(0.62))
                    }
                }
                .padding(.vertical, 7)
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 6)
        .background(.white.opacity(0.07), in: RoundedRectangle(cornerRadius: 12))
        .padding(.leading, 12)
        .padding(.bottom, 8)
    }
}

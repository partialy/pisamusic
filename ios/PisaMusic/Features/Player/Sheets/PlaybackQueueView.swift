import SwiftUI
import UIKit

/// 播放队列列表与播放模式入口。
struct PlaybackQueueView: View {
    @Environment(PlaybackStore.self) private var playback
    @Environment(\.dismiss) private var dismiss
    @State private var hasPositionedQueue = false

    var body: some View {
        NavigationStack {
            Group {
                if playback.queue.isEmpty {
                    ContentUnavailableView {
                        Label { Text("播放队列为空") } icon: { PisaIcon("music.note.list", size: 42) }
                    }
                } else {
                    ScrollViewReader { proxy in
                        ScrollView {
                            LazyVStack(spacing: 6) {
                                ForEach(Array(playback.queue.enumerated()), id: \.offset) { index, track in
                                    queueRow(track, at: index)
                                        .id(index)
                                }
                            }
                            .padding(.horizontal, 14)
                            .padding(.top, 8)
                            .padding(.bottom, 16)
                        }
                        .onScrollGeometryChange(for: Bool.self) { geometry in
                            geometry.containerSize.height > 0 && geometry.contentSize.height > geometry.containerSize.height
                        } action: { _, canScroll in
                            // 半高弹层完成布局后再定位一次，避免初始高度尚未确定时定位失效。
                            guard canScroll, !hasPositionedQueue else { return }
                            hasPositionedQueue = true
                            Task { @MainActor in
                                await Task.yield()
                                proxy.scrollTo(playback.currentIndex, anchor: .center)
                            }
                        }
                    }
                }
            }
            .navigationTitle("播放队列")
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(.hidden, for: .navigationBar)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button {
                        UIImpactFeedbackGenerator(style: .light).impactOccurred()
                        playback.togglePlayMode()
                    } label: {
                        PisaIcon(playback.playMode.symbol, size: 20)
                    }
                    .accessibilityLabel("切换播放模式")
                    .accessibilityValue(playback.playMode.title)
                }

                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }

    private func queueRow(_ track: TrackSummary, at index: Int) -> some View {
        let isCurrent = playback.currentIndex == index

        return Button {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            playback.selectTrack(at: index)
        } label: {
            HStack(spacing: 12) {
                MusicArtworkView(asset: track.artwork, cornerRadius: 12)
                    .frame(width: 48, height: 48)
                VStack(alignment: .leading, spacing: 3) {
                    Text(track.title)
                        .font(.subheadline.weight(isCurrent ? .bold : .medium))
                        .foregroundStyle(isCurrent ? PisaTheme.brand : .white)
                        .lineLimit(1)
                    Text("\(track.artist) · \(track.album)")
                        .font(.caption)
                        .foregroundStyle(.white.opacity(0.64))
                        .lineLimit(1)
                }
                Spacer()
                if isCurrent {
                    PisaIcon(playback.isPlaying ? "waveform" : "pause.fill", size: 22)
                        .foregroundStyle(PisaTheme.brand)
                        .accessibilityHidden(true)
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(
                isCurrent ? .white.opacity(0.12) : .clear,
                in: RoundedRectangle(cornerRadius: 16, style: .continuous)
            )
            .contentShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isCurrent ? .isSelected : [])
        .accessibilityValue(isCurrent ? (playback.isPlaying ? "正在播放" : "已暂停") : "")
    }
}

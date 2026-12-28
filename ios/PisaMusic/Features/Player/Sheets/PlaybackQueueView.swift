import SwiftUI
import UIKit

/// iOS 原生半透明大圆角播放队列 Sheet，顶栏集成播放模式一键切换胶囊。
struct PlaybackQueueView: View {
    @Environment(PlaybackStore.self) private var playback
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Group {
                if playback.queue.isEmpty {
                    ContentUnavailableView {
                        Label { Text("播放队列为空") } icon: { PisaIcon("music.note.list", size: 42) }
                    }
                } else {
                    ScrollView {
                        LazyVStack(spacing: 6) {
                            ForEach(Array(playback.queue.enumerated()), id: \.element.id) { index, track in
                                let isCurrent = playback.currentTrack?.id == track.id
                                Button {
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
                            }
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                    }
                    .scrollContentBackground(.hidden)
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
                        Label { Text(playback.playMode.title) } icon: { PisaIcon.image(for: playback.playMode.symbol) }
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(.white.opacity(0.14), in: Capsule())
                    }
                    .buttonStyle(.plain)
                }

                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
        .preferredColorScheme(.dark)
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .presentationCornerRadius(34)
        .presentationBackground(.thinMaterial)
    }
}

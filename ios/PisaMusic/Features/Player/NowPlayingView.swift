import SwiftUI

struct NowPlayingView: View {
    let safeArea: EdgeInsets
    let close: () -> Void
    @Environment(PlaybackStore.self) private var playback
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var showsQueue = false

    var body: some View {
        VStack(spacing: 16) {
            header

            GeometryReader { proxy in
                let wide = proxy.size.width >= 680 && !dynamicTypeSize.isAccessibilitySize
                ScrollView {
                    Group {
                        if wide {
                            HStack(alignment: .center, spacing: 42) {
                                artwork.frame(maxWidth: 400)
                                PlayerControlsView { showsQueue = true }
                                    .frame(maxWidth: 400)
                            }
                        } else {
                            VStack(spacing: 28) {
                                artwork
                                    .frame(maxWidth: min(max(1, proxy.size.width - 16), 350))
                                PlayerControlsView { showsQueue = true }
                                    .frame(maxWidth: 390)
                            }
                        }
                    }
                    .padding(.vertical, 12)
                    .frame(maxWidth: .infinity, minHeight: proxy.size.height)
                }
                .scrollIndicators(.hidden)
            }
        }
        .padding(.horizontal, 26)
        .padding(.top, safeArea.top + 8)
        .padding(.bottom, safeArea.bottom + 12)
        .background {
            LinearGradient(
                colors: [PisaTheme.ambientTop, PisaTheme.ambientMiddle, PisaTheme.canvas],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
        }
        .sheet(isPresented: $showsQueue) {
            PlaybackQueueView()
                .environment(playback)
        }
    }

    private var header: some View {
        VStack(spacing: 12) {
            Capsule()
                .fill(PisaTheme.tertiary.opacity(0.55))
                .frame(width: 36, height: 5)
                .accessibilityHidden(true)

            HStack {
                Button("收起播放器", systemImage: "chevron.down", action: close)
                    .labelStyle(.iconOnly)
                    .buttonStyle(.glass)
                Spacer()
                VStack(spacing: 3) {
                    Text("正在播放")
                        .font(.headline.weight(.bold))
                    Text("Pisa Music")
                        .font(.caption)
                        .foregroundStyle(PisaTheme.secondary)
                }
                Spacer()
                Button("播放队列", systemImage: "list.bullet") {
                    showsQueue = true
                }
                .labelStyle(.iconOnly)
                .buttonStyle(.glass)
            }
            .foregroundStyle(PisaTheme.text)
        }
    }

    private var artwork: some View {
        MusicArtworkView(asset: playback.currentTrack?.artwork ?? "DefaultTrackCover", cornerRadius: 22)
            .shadow(color: .black.opacity(0.16), radius: 22, y: 10)
    }
}

#if DEBUG
#Preview("播放器 · 示例") {
    NowPlayingView(safeArea: EdgeInsets(), close: {})
        .environment(PlaybackStore.mock())
}
#endif

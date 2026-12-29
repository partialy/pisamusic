import SwiftUI
import UIKit

/// 竖屏歌词态舞台：顶部紧凑小封面 + 歌名歌手 + 更多（支持共享飞行过渡与形变锚点上报）。
struct AppleLyricsStageView: View {
    let track: TrackSummary?
    @Environment(PlaybackStore.self) private var playback
    @Binding var showTranslation: Bool
    @Binding var showRomanization: Bool
    let isPureLyricsMode: Bool
    let queueExpanded: Bool
    @Binding var queueTab: PlaybackQueueTab
    let bottomPanelHeight: CGFloat
    var lyricsBodyAlpha: Double = 1.0
    var moreButtonAlpha: Double = 1.0
    var hideHeaderIdentity: Bool = false
    var stageNamespace: Namespace.ID? = nil
    var onSmallCoverFrame: ((CGRect) -> Void)? = nil
    var onHeaderTitleFrame: ((CGRect) -> Void)? = nil
    var onDoubleTapCover: () -> Void
    var onMore: (PlayerMoreAction) -> Void
    var onUserInteraction: () -> Void
    var onRestoreFromPure: () -> Void
    var onScrollStateChanged: (Bool) -> Void
    let onSeek: (TimeInterval) -> Void

    var body: some View {
        VStack(spacing: 0) {
            header
                .padding(.horizontal, 24)
                .padding(.top, 4)
                .padding(.bottom, 10)

            if queueExpanded {
                PlaybackQueuePanel(selection: $queueTab)
                    .padding(.horizontal, 6)
                    .padding(.bottom, bottomPanelHeight + 8)
                    .opacity(lyricsBodyAlpha)
            } else {
                ZStack {
                    TimelineView(.periodic(from: .now, by: 0.25)) { context in
                        AppleLyricsListView(
                            lyrics: track?.lyrics ?? [],
                            currentTime: playback.position(at: context.date),
                            showTranslation: $showTranslation,
                            showRomanization: $showRomanization,
                            bottomPadding: isPureLyricsMode ? 0 : bottomPanelHeight,
                            isPureLyricsMode: isPureLyricsMode,
                            onUserInteraction: onUserInteraction,
                            onScrollStateChanged: onScrollStateChanged,
                            onSeek: onSeek
                        )
                        .id(track?.id)
                    }
                    .opacity(lyricsBodyAlpha)

                    if isPureLyricsMode {
                        VStack {
                            Spacer()
                            Color.clear
                                .frame(height: max(180, bottomPanelHeight + 48))
                                .contentShape(Rectangle())
                                .onTapGesture {
                                    onRestoreFromPure()
                                }
                        }
                    }
                }
            }
        }
    }

    private var header: some View {
        HStack(spacing: 14) {
            matchedSmallCover
                .frame(width: 50, height: 50)
                .opacity(hideHeaderIdentity ? 0 : 1)
                .onGeometryChange(for: CGRect.self) { proxy in
                    proxy.frame(in: .named(PlayerPresentationHostCoordinateSpace.expandedName))
                } action: { rect in
                    onSmallCoverFrame?(rect)
                }
                .onTapGesture(count: 2) {
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    onDoubleTapCover()
                }

            matchedHeaderTitle
                .frame(maxWidth: .infinity, alignment: .leading)
                .opacity(hideHeaderIdentity ? 0 : 1)
                .onGeometryChange(for: CGRect.self) { proxy in
                    proxy.frame(in: .named(PlayerPresentationHostCoordinateSpace.expandedName))
                } action: { rect in
                    onHeaderTitleFrame?(rect)
                }

            matchedMoreButton
                .opacity(moreButtonAlpha)
        }
    }

    @ViewBuilder
    private var matchedSmallCover: some View {
        let base = MusicArtworkView(asset: track?.artwork ?? "DefaultTrackCover", cornerRadius: 14)
            .shadow(color: .black.opacity(0.28), radius: 8, y: 4)
        if let stageNamespace, !hideHeaderIdentity {
            base.matchedGeometryEffect(id: "playerCover", in: stageNamespace)
        } else {
            base
        }
    }

    @ViewBuilder
    private var matchedHeaderTitle: some View {
        let base = VStack(alignment: .leading, spacing: 3) {
            Text(track?.title ?? "暂无播放")
                .font(.system(size: 16.5, weight: .bold))
                .foregroundStyle(.white)
                .lineLimit(1)

            HStack(spacing: 6) {
                Text(track?.artist ?? "选择音乐开始播放")
                    .font(.system(size: 14))
                    .foregroundStyle(.white.opacity(0.72))
                    .lineLimit(1)

                if let tag = track?.sourceTag, !tag.isEmpty {
                    Text(tag)
                        .font(.system(size: 10, weight: .semibold))
                        .foregroundStyle(.white.opacity(0.88))
                        .padding(.horizontal, 6)
                        .padding(.vertical, 1.5)
                        .background(.white.opacity(0.18), in: Capsule())
                }
            }
        }
        if let stageNamespace, !hideHeaderIdentity {
            base.matchedGeometryEffect(id: "playerTitleBlock", in: stageNamespace)
        } else {
            base
        }
    }

    @ViewBuilder
    private var matchedMoreButton: some View {
        let base = PlayerMoreMenu(showTranslation: showTranslation, onAction: onMore)
        if let stageNamespace {
            base.matchedGeometryEffect(id: "playerMoreButton", in: stageNamespace)
        } else {
            base
        }
    }
}

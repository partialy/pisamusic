import SwiftUI
import UIKit

/// iOS 原生半透明大圆角风格「更多操作」面板：
/// - 顶部歌曲信息卡片 + 快捷收藏按钮；
/// - 4 枚大圆角快捷磁贴（收藏 / 定时 / 倍速 / 音质）；
/// - inset-grouped 分组列表卡片，底层流光背景色通过系统 thinMaterial 自然透出。
struct AppleMoreActionsSheet: View {
    enum ActionType {
        case favorite
        case listenTogether
        case addToPlaylist
        case sleepTimer
        case download
        case tuning
        case effects
        case quality
        case detail
        case share
        case toggleTranslation
        case flowBackground
    }

    private struct QuickTileItem: Identifiable {
        let id = UUID()
        let symbol: String
        let title: String
        var isActive: Bool = false
        var activeColor: Color = Color(red: 1.0, green: 0.36, blue: 0.42)
        let action: ActionType
    }

    private struct ListRowItem: Identifiable {
        let id = UUID()
        let symbol: String
        let title: String
        var value: String? = nil
        var isActive: Bool = false
        let action: ActionType
    }

    let track: TrackSummary
    let isLiked: Bool
    let qualityLabel: String
    let sleepTimerMinutes: Int?
    let showTranslation: Bool
    let onAction: (ActionType) -> Void

    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 16) {
                    songHeaderCard

                    quickTilesRow

                    groupedActionCard(rows: [
                        ListRowItem(symbol: "person.2.wave.2", title: "一起听", action: .listenTogether),
                        ListRowItem(symbol: "text.badge.plus", title: "添加到歌单", action: .addToPlaylist),
                        ListRowItem(symbol: "arrow.down.circle", title: "下载", action: .download),
                        ListRowItem(symbol: "slider.vertical.3", title: "音效", action: .effects),
                    ])

                    groupedActionCard(rows: [
                        ListRowItem(symbol: "info.circle", title: "歌曲详情", action: .detail),
                        ListRowItem(symbol: "square.and.arrow.up", title: "分享", action: .share),
                        ListRowItem(
                            symbol: "captions.bubble",
                            title: showTranslation ? "隐藏译文" : "显示译文",
                            value: showTranslation ? "已开启" : "已关闭",
                            isActive: showTranslation,
                            action: .toggleTranslation
                        ),
                    ])

                    groupedActionCard(rows: [
                        ListRowItem(symbol: "sparkles", title: "流光背景设置", action: .flowBackground),
                    ])
                }
                .padding(.horizontal, 16)
                .padding(.top, 8)
                .padding(.bottom, 24)
            }
            .scrollContentBackground(.hidden)
            .navigationTitle("更多操作")
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(.hidden, for: .navigationBar)
            .toolbar {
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

    private var songHeaderCard: some View {
        HStack(spacing: 14) {
            MusicArtworkView(asset: track.artwork, cornerRadius: 14)
                .frame(width: 54, height: 54)
                .shadow(color: .black.opacity(0.22), radius: 8, y: 4)

            VStack(alignment: .leading, spacing: 4) {
                Text(track.title)
                    .font(.headline.weight(.bold))
                    .foregroundStyle(.white)
                    .lineLimit(1)
                Text("\(track.artist) · \(track.album)")
                    .font(.subheadline)
                    .foregroundStyle(.white.opacity(0.70))
                    .lineLimit(1)
            }

            Spacer(minLength: 8)

            Button {
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                trigger(.favorite)
            } label: {
                Image(systemName: isLiked ? "heart.fill" : "heart")
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(isLiked ? Color(red: 1.0, green: 0.36, blue: 0.42) : .white.opacity(0.88))
                    .frame(width: 38, height: 38)
                    .background(.white.opacity(0.12), in: Circle())
            }
            .buttonStyle(PressScaleButtonStyle(pressedScale: 0.88))
            .accessibilityLabel(isLiked ? "取消收藏" : "收藏")
        }
        .padding(14)
        .background(.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
    }

    private var quickTilesRow: some View {
        let tiles: [QuickTileItem] = [
            QuickTileItem(
                symbol: isLiked ? "heart.fill" : "heart",
                title: isLiked ? "已喜欢" : "喜欢",
                isActive: isLiked,
                action: .favorite
            ),
            QuickTileItem(
                symbol: "alarm",
                title: sleepTimerMinutes.map { "\($0) 分钟" } ?? "定时",
                isActive: sleepTimerMinutes != nil,
                activeColor: Color(red: 0.20, green: 0.83, blue: 0.60),
                action: .sleepTimer
            ),
            QuickTileItem(
                symbol: "speedometer",
                title: "倍速调音",
                action: .tuning
            ),
            QuickTileItem(
                symbol: "hifispeaker",
                title: qualityLabel,
                action: .quality
            ),
        ]

        return HStack(spacing: 10) {
            ForEach(tiles) { tile in
                Button {
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    trigger(tile.action)
                } label: {
                    VStack(spacing: 8) {
                        Image(systemName: tile.symbol)
                            .font(.system(size: 20, weight: .semibold))
                            .foregroundStyle(tile.isActive ? tile.activeColor : .white)
                        Text(tile.title)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.white.opacity(0.86))
                            .lineLimit(1)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 14)
                    .background(
                        tile.isActive ? tile.activeColor.opacity(0.18) : .white.opacity(0.08),
                        in: RoundedRectangle(cornerRadius: 20, style: .continuous)
                    )
                }
                .buttonStyle(PressScaleButtonStyle(pressedScale: 0.93))
            }
        }
    }

    private func groupedActionCard(rows: [ListRowItem]) -> some View {
        VStack(spacing: 0) {
            ForEach(Array(rows.enumerated()), id: \.element.id) { index, row in
                Button {
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    trigger(row.action)
                } label: {
                    HStack(spacing: 14) {
                        Image(systemName: row.symbol)
                            .font(.system(size: 17, weight: .medium))
                            .foregroundStyle(row.isActive ? Color(red: 0.22, green: 0.74, blue: 0.97) : .white.opacity(0.92))
                            .frame(width: 24)

                        Text(row.title)
                            .font(.body)
                            .foregroundStyle(.white)

                        Spacer()

                        if let value = row.value {
                            Text(value)
                                .font(.subheadline)
                                .foregroundStyle(.white.opacity(0.55))
                        }

                        Image(systemName: "chevron.right")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.white.opacity(0.35))
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 14)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)

                if index < rows.count - 1 {
                    Divider()
                        .overlay(.white.opacity(0.10))
                        .padding(.leading, 54)
                }
            }
        }
        .background(.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
    }

    private func trigger(_ action: ActionType) {
        dismiss()
        Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(160))
            onAction(action)
        }
    }
}

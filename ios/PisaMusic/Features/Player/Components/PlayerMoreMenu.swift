import SwiftUI

enum PlayerMoreAction {
    case favorite, addToPlaylist, listenTogether, sleepTimer, download
    case tuning, effects, quality, detail, toggleTranslation, lyricSettings, flowBackground
}

/// 歌名右侧的系统锚点菜单，快捷入口使用原生横向调色板。
struct PlayerMoreMenu: View {
    @Environment(PlaybackStore.self) private var playback
    let showTranslation: Bool
    let onAction: (PlayerMoreAction) -> Void
    var usesMiniPlayerTrigger = false

    var body: some View {
        Menu {
            if let track = playback.currentTrack {
                ControlGroup {
                    action("添加", "text.badge.plus", .addToPlaylist)
                    action(playback.isFavorite(track) ? "已收藏" : "收藏",
                           playback.isFavorite(track) ? "heart.fill" : "heart", .favorite)
                    ShareLink(item: "\(track.title) · \(track.artist)") {
                        Label { Text("分享") } icon: { PisaIcon.image(for: "square.and.arrow.up") }
                    }
                }
                .controlGroupStyle(.palette)

                Section {
                    action("一起听", "person.2.wave.2", .listenTogether)
                    action("下载", "arrow.down.circle", .download)
                }

                Section {
                    action("音质 · \(playback.selectedQuality.badgeText)", "hifispeaker", .quality)
                    action("倍速调音", "speedometer", .tuning)
                    action(playback.sleepTimerMinutes.map { "定时关闭 · \($0) 分钟" } ?? "定时关闭", "alarm", .sleepTimer)
                    action("音效", "slider.vertical.3", .effects)
                }

                Section {
                    action("歌曲详情", "info.circle", .detail)
                    action(showTranslation ? "隐藏译文" : "显示译文", "captions.bubble", .toggleTranslation)
                    action("歌词设置", "captions.bubble", .lyricSettings)
                    action("流光背景设置", "sparkles", .flowBackground)
                }
            }
        } label: {
            if usesMiniPlayerTrigger {
                MiniPlayerControl.more.icon(in: playback, layout: .tablet)
                    .foregroundStyle(playback.currentTrack == nil ? PisaTheme.tertiary : PisaTheme.text)
                    .frame(width: MiniPlayerLayout.buttonSize, height: MiniPlayerLayout.buttonSize)
                    .contentShape(Rectangle())
            } else {
                PisaIcon("ellipsis", size: 18, weight: .bold)
                    .foregroundStyle(.white)
                    .frame(width: 34, height: 34)
                    .nativeGlassSurface(in: Circle(), tint: .white.opacity(0.14))
            }
        }
        .menuStyle(.borderlessButton)
        .menuOrder(.fixed)
        .accessibilityLabel("更多操作")
        .disabled(playback.currentTrack == nil)
    }

    private func action(_ title: String, _ symbol: String, _ item: PlayerMoreAction) -> some View {
        Button { onAction(item) } label: {
            Label { Text(title) } icon: { PisaIcon.image(for: symbol) }
        }
    }
}

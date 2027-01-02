import SwiftUI

enum PlayerMoreAction {
    case favorite, addToPlaylist, appendQueue, listenTogether, sleepTimer, download
    case tuning, effects, quality, detail, toggleTranslation, lyricSettings, flowBackground
}

/// 歌名右侧的系统锚点菜单，快捷入口使用原生横向调色板。
struct PlayerMoreMenu: View {
    @Environment(PlaybackStore.self) private var playback
    @Environment(\.bootstrapStore) private var bootstrapStore
    let showTranslation: Bool
    let onAction: (PlayerMoreAction) -> Void
    var usesMiniPlayerTrigger = false

    var body: some View {
        Menu {
            if let track = playback.currentTrack {
                let availability = TrackActionAvailability(track: track, configuration: bootstrapStore?.configuration)
                ControlGroup {
                    Button { onAction(.addToPlaylist) } label: {
                        TrackMenuLabel(action: .addToPlaylist, titleOverride: "添加")
                    }
                    .disabled(!availability.supports("playlist"))
                    Button { onAction(.favorite) } label: {
                        TrackMenuLabel(action: .favorite, favorite: playback.isFavorite(track))
                    }
                    .disabled(!playback.canToggleFavorite(track))
                    if availability.shows(.share) { TrackShareLink(track: track) }
                }
                .controlGroupStyle(.palette)

                if availability.shows(.listenTogether) || availability.shows(.download) {
                    Section {
                        if availability.shows(.listenTogether) {
                            Button { onAction(.listenTogether) } label: { TrackMenuLabel(action: .listenTogether) }
                        }
                        if availability.shows(.download) {
                            Button { onAction(.download) } label: { TrackMenuLabel(action: .download) }
                        }
                    }
                }

                Section {
                    Button { onAction(.appendQueue) } label: { TrackMenuLabel(action: .appendQueue) }
                        .disabled(!availability.canPlay)
                    action("音质 · \(playback.qualityBadgeText)", "hifispeaker", .quality)
                    action("倍速调音", "speedometer", .tuning)
                    action(playback.sleepTimerMinutes.map { "定时关闭 · \($0) 分钟" } ?? "定时关闭", "alarm", .sleepTimer)
                    action("音效", "slider.vertical.3", .effects)
                }

                Section {
                    Button { onAction(.detail) } label: { TrackMenuLabel(action: .detail) }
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

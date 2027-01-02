import SwiftUI

/// 单曲「更多」菜单显示项配置，按业务场景裁剪菜单项。
struct TrackMenuOptions: Equatable {
    var showPlay = true
    var showPlayNext = true
    var showFavorite = true
    var showAddToPlaylist = true
    var showDownload = true
    var showListenTogether = true
    var showArtist = true
    var showComments = true
    var showDetail = true
    var showShare = true
    var showNFC = true

    static let standard = Self()
    static let localOnly = Self(
        showDownload: false,
        showListenTogether: false,
        showComments: false,
        showShare: false,
        showNFC: false
    )
}

/// 列表上下文注入的单曲扩展操作（如本地音乐移除、自建歌单移出）。
struct TrackMenuExtraAction: Identifiable {
    let id: String
    let title: String
    let symbol: String
    var role: ButtonRole? = nil
    let action: () -> Void
}

/// 全端通用单曲「更多」原生锚点菜单，对照 Android `SongMoreMenu` 组织分区与图标。
struct TrackRowMenu: View {
    let track: TrackSummary
    let queue: [TrackSummary]
    var symbol = "ellipsis"
    var queueTitle: String? = nil
    var options: TrackMenuOptions = .standard
    var extraActions: [TrackMenuExtraAction] = []

    @Environment(PlaybackStore.self) private var playback
    @Environment(\.postMessage) private var postMessage

    private var isLocalOnly: Bool {
        track.syncSource == "local" || (track.localMedia != nil && track.syncSource == nil)
    }

    private var isFavorite: Bool {
        playback.isFavorite(track)
    }

    private var canPlay: Bool {
        track.playable != false
    }

    private var shareText: String {
        track.artist.isEmpty ? track.title : "\(track.title) · \(track.artist)"
    }

    var body: some View {
        let onlineAllowed = !isLocalOnly

        Menu {
            if options.showPlay || options.showPlayNext || options.showFavorite {
                Section {
                    if options.showPlay {
                        menuButton("播放", "play.fill") {
                            playback.play(track, queue: queue, queueTitle: queueTitle)
                        }
                        .disabled(!canPlay)
                    }
                    if options.showPlayNext {
                        menuButton("下一首播放", "text.line.first.and.arrowtriangle.forward") {
                            playback.enqueueNext(track)
                            postMessage(.init("已添加到下一首播放", tone: .success))
                        }
                        .disabled(!canPlay)
                    }
                    if options.showFavorite {
                        menuButton(
                            isFavorite ? "取消收藏" : "收藏",
                            isFavorite ? "heart.fill" : "heart"
                        ) {
                            let willFavorite = !isFavorite
                            let usesAccount = playback.usesAccountFavorites(for: track)
                            playback.toggleFavorite(track)
                            if !usesAccount {
                                postMessage(.init(willFavorite ? "已加入收藏" : "已取消收藏", tone: .success))
                            }
                        }
                    }
                }
            }

            if options.showAddToPlaylist || (options.showDownload && onlineAllowed) || (options.showListenTogether && onlineAllowed) {
                Section {
                    if options.showAddToPlaylist {
                        placeholderButton("添加到歌单", "text.badge.plus", "添加到歌单功能将在后续版本开放")
                    }
                    if options.showDownload && onlineAllowed {
                        placeholderButton("下载", "arrow.down.circle", "下载功能将在后续版本开放")
                    }
                    if options.showListenTogether && onlineAllowed {
                        placeholderButton("一起听", "person.2.wave.2", "一起听功能将在后续版本开放")
                    }
                }
            }

            if options.showArtist || (options.showComments && onlineAllowed) || options.showDetail || (options.showShare && onlineAllowed) || (options.showNFC && onlineAllowed) {
                Section {
                    if options.showArtist {
                        placeholderButton("查看歌手", "mic", "查看歌手功能将在后续版本开放")
                    }
                    if options.showComments && onlineAllowed {
                        placeholderButton("查看评论", "bubble.left", "歌曲评论功能将在后续版本开放")
                    }
                    if options.showDetail {
                        placeholderButton("歌曲详情", "info.circle", "歌曲详情功能将在后续版本开放")
                    }
                    if options.showShare && onlineAllowed {
                        ShareLink(item: shareText) {
                            Label { Text("分享") } icon: { PisaIcon.image(for: "square.and.arrow.up") }
                        }
                    }
                    if options.showNFC && onlineAllowed {
                        placeholderButton("写入 NFC", "wave.3.right.circle", "写入 NFC 功能将在后续版本开放")
                    }
                }
            }

            if !extraActions.isEmpty {
                Section {
                    ForEach(extraActions) { item in
                        Button(role: item.role, action: item.action) {
                            Label { Text(item.title) } icon: { PisaIcon.image(for: item.symbol) }
                        }
                    }
                }
            }
        } label: {
            PisaIcon(symbol, size: 24)
                .foregroundStyle(PisaTheme.secondary)
                .frame(width: 32, height: 44)
                .contentShape(Rectangle())
                .accessibilityLabel("更多操作")
        }
        .menuOrder(.fixed)
    }

    private func menuButton(_ title: String, _ icon: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Label { Text(title) } icon: { PisaIcon.image(for: icon) }
        }
    }

    private func placeholderButton(_ title: String, _ icon: String, _ message: String) -> some View {
        menuButton(title, icon) {
            postMessage(.init(message, tone: .info))
        }
    }
}

import SwiftUI

/// 单曲操作的名称、图标和可用性共用同一份定义。
enum TrackMenuAction: String, CaseIterable {
    case play, playNext, appendQueue, favorite, addToPlaylist, download, listenTogether, artist, comments, detail, share, nfc

    static let sections: [[Self]] = [
        [.play, .playNext, .appendQueue, .favorite],
        [.addToPlaylist, .download, .listenTogether],
        [.artist, .comments, .detail, .share, .nfc]
    ]

    var title: String {
        switch self {
        case .play: "播放"
        case .playNext: "下一首播放"
        case .appendQueue: "添加到播放队列"
        case .favorite: "收藏"
        case .addToPlaylist: "添加到歌单"
        case .download: "下载"
        case .listenTogether: "一起听"
        case .artist: "查看歌手"
        case .comments: "查看评论"
        case .detail: "歌曲详情"
        case .share: "分享"
        case .nfc: "写入 NFC"
        }
    }

    var symbol: String {
        switch self {
        case .play: "play.fill"
        case .playNext: "text.line.first.and.arrowtriangle.forward"
        case .appendQueue: "list.bullet"
        case .favorite: "heart"
        case .addToPlaylist: "text.badge.plus"
        case .download: "arrow.down.circle"
        case .listenTogether: "person.2.wave.2"
        case .artist: "music.artist"
        case .comments: "music.comments"
        case .detail: "info.circle"
        case .share: "square.and.arrow.up"
        case .nfc: "wave.3.right.circle"
        }
    }

    var requiresOnline: Bool {
        switch self {
        case .download, .listenTogether, .artist, .comments, .share, .nfc: true
        default: false
        }
    }
}

struct TrackMenuOptions: Equatable {
    var actions: Set<TrackMenuAction> = Set(TrackMenuAction.allCases)
    static let standard = Self()
}

/// 菜单读取与音乐业务相同的启动配置。本地文件使用自己的能力判断。
struct TrackActionAvailability {
    let track: TrackSummary
    let configuration: GatewayBootstrap?
    var contextSource: MusicSourceBadgeIdentity? = nil

    var isLocal: Bool { track.isLocalMusic || contextSource?.source == .local }

    func supports(_ capability: String) -> Bool {
        if isLocal { return ["play", "favorite", "playlist"].contains(capability) }
        guard let configuration, let source = track.syncSource else { return true }
        return configuration.supports(source: source, capability: capability)
    }

    var canPlay: Bool { track.playable != false && supports("play") }

    func shows(_ action: TrackMenuAction) -> Bool {
        if action.requiresOnline, isLocal { return false }
        switch action {
        case .download: return canPlay && supports("download") && configuration?.userPermissions?.downloadEnabled != false
        case .listenTogether: return canPlay
        case .artist: return !track.artist.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        case .share, .nfc: return supports("share")
        default: return true
        }
    }
}

struct TrackMenuLabel: View {
    let action: TrackMenuAction
    var favorite = false
    var titleOverride: String? = nil

    var body: some View {
        Label {
            Text(titleOverride ?? (action == .favorite && favorite ? "取消收藏" : action.title))
        } icon: {
            PisaIcon.image(for: action == .favorite && favorite ? "heart.fill" : action.symbol)
        }
    }
}

/// 行与播放器共用系统分享入口，当前仅分享曲目文字。
struct TrackShareLink: View {
    let track: TrackSummary

    var body: some View {
        ShareLink(item: track.artist.isEmpty ? track.title : "\(track.title) · \(track.artist)") {
            TrackMenuLabel(action: .share)
        }
    }
}

struct TrackMenuExtraAction: Identifiable {
    let id: String
    let title: String
    let symbol: String
    var role: ButtonRole? = nil
    let action: () -> Void
}

/// 单曲更多菜单，按能力裁剪分区，列表仅注入需要的上下文操作。
struct TrackRowMenu: View {
    let track: TrackSummary
    let queue: [TrackSummary]
    var symbol = "ellipsis"
    var queueTitle: String? = nil
    var options: TrackMenuOptions = .standard
    var contextSource: MusicSourceBadgeIdentity? = nil
    var excludedPlaylist: MusicCollectionReference? = nil
    var extraActions: [TrackMenuExtraAction] = []

    @Environment(PlaybackStore.self) private var playback
    @Environment(\.bootstrapStore) private var bootstrapStore
    @Environment(\.postMessage) private var postMessage
    @Environment(\.openTrackDetail) private var openTrackDetail
    @Environment(\.openAddTracks) private var openAddTracks
    @Environment(\.openDownload) private var openDownload

    private var availability: TrackActionAvailability {
        .init(track: track, configuration: bootstrapStore?.configuration, contextSource: contextSource)
    }

    var body: some View {
        let availability = availability
        Menu {
            ForEach(TrackMenuAction.sections.indices, id: \.self) { index in
                let actions = TrackMenuAction.sections[index].filter { options.actions.contains($0) && availability.shows($0) }
                if !actions.isEmpty {
                    Section {
                        ForEach(actions, id: \.self) { action in
                            item(action, availability: availability)
                        }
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
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .menuStyle(.borderlessButton)
        .menuOrder(.fixed)
        .accessibilityLabel("更多操作")
    }

    @ViewBuilder private func item(_ action: TrackMenuAction, availability: TrackActionAvailability) -> some View {
        switch action {
        case .share:
            TrackShareLink(track: track)
        case .play:
            Button { playback.play(track, queue: queue, queueTitle: queueTitle) } label: { TrackMenuLabel(action: action) }
                .disabled(!availability.canPlay)
        case .playNext:
            Button {
                let changed = playback.enqueueNext(track)
                postMessage(.init(changed ? "已添加到下一首播放" : "歌曲已在下一首播放的位置", tone: changed ? .success : .info))
            } label: { TrackMenuLabel(action: action) }
                .disabled(!availability.canPlay || !playback.canEnqueueNext(track))
        case .appendQueue:
            Button {
                postMessage(playback.appendToQueue([track]).message(target: "播放队列"))
            } label: { TrackMenuLabel(action: action) }
            .disabled(!availability.canPlay)
        case .addToPlaylist:
            Button {
                openAddTracks(.init(tracks: [track], excludedPlaylist: excludedPlaylist))
            } label: { TrackMenuLabel(action: action) }
            .disabled(!availability.supports("playlist"))
        case .favorite:
            Button { playback.toggleFavorite(track) } label: { TrackMenuLabel(action: action, favorite: playback.isFavorite(track)) }
                .disabled(!playback.canToggleFavorite(track))
        case .detail:
            Button { openTrackDetail(.init(track: track, contextSource: contextSource)) } label: { TrackMenuLabel(action: action) }
        case .download:
            Button { openDownload([track]) } label: { TrackMenuLabel(action: action) }
        default:
            Button {
                postMessage(.init("\(action.title)功能将在后续版本开放", tone: .info))
            } label: { TrackMenuLabel(action: action) }

        }
    }
}

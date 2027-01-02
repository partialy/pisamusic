import SwiftUI

enum MiniPlayerControl: Hashable {
    case favorite, previous, playPause, next, mode, more, queue

    func isEnabled(in playback: PlaybackStore) -> Bool {
        switch self {
        case .favorite: playback.canToggleFavorite(playback.currentTrack)
        case .more: playback.currentTrack != nil
        case .previous, .next: playback.canPlayNext
        case .playPause: playback.canTogglePlayback
        case .mode, .queue: true
        }
    }

    func accessibilityLabel(in playback: PlaybackStore) -> String {
        switch self {
        case .favorite: playback.isFavorite(playback.currentTrack) ? "取消收藏" : "收藏"
        case .previous: "上一首"
        case .playPause: playback.wantsPlayback ? "暂停" : "播放"
        case .next: "下一首"
        case .mode: "切换播放模式，当前(playback.playMode.title)"
        case .more: "更多操作"
        case .queue: "展开播放队列"
        }
    }

    func tint(in playback: PlaybackStore, primary: Color, secondary: Color, disabled: Color) -> Color {
        guard isEnabled(in: playback) else { return disabled }
        switch self {
        case .favorite: return playback.isFavorite(playback.currentTrack) ? FeatureTone.rose.accent : secondary
        case .mode: return playback.playMode == .order ? secondary : primary
        default: return primary
        }
    }

    @ViewBuilder
    func icon(in playback: PlaybackStore, layout: MiniPlayerLayout) -> some View {
        switch self {
        case .favorite:
            PisaIcon(playback.isFavorite(playback.currentTrack) ? "heart.fill" : "heart", size: 23, weight: .semibold)
        case .previous, .next:
            PlayerSkipIcon(direction: self == .previous ? .previous : .next, size: layout.skipIconSize)
        case .playPause:
            PlayerPlayPauseIcon(isPlaying: playback.wantsPlayback, size: layout.playIconSize)
        case .mode:
            PisaIcon(playback.playMode.symbol, size: 22, weight: .semibold)
        case .more:
            PisaIcon("ellipsis", size: 22, weight: .bold)
        case .queue:
            PisaIcon("list.bullet", size: 24, weight: .semibold)
        }
    }
}

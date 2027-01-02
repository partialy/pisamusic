import SwiftUI

struct TrackRow: View {
    let track: TrackSummary
    let queue: [TrackSummary]
    var showsFavorite = false
    var showsAlbum = true
    var queueTitle: String? = nil
    var menuOptions: TrackMenuOptions = .standard
    var extraMenuActions: [TrackMenuExtraAction] = []
    @Environment(PlaybackStore.self) private var playback

    var body: some View {
        let state = TrackPlaybackState(isCurrent: playback.currentTrack?.id == track.id, isPlaying: playback.isPlaying)

        HStack(spacing: 8) {
            Button {
                playback.play(track, queue: queue, queueTitle: queueTitle)
            } label: {
                HStack(spacing: 11) {
                    TrackPlaybackArtwork(asset: track.artwork, cornerRadius: 12, state: state, remoteURL: track.remoteArtworkURL, reference: track.artworkReference)
                        .frame(width: 46, height: 46)
                    VStack(alignment: .leading, spacing: 4) {
                        Text(track.title)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(state.color(normal: PisaTheme.text))
                            .lineLimit(1)
                        HStack(spacing: 5) {
                            TrackSourceBadge(identity: track.sourceBadge, isActive: track.playable != false)
                            Text(showsAlbum ? "\(track.artist) · \(track.album)" : track.artist)
                                .font(.caption).foregroundStyle(state.color(normal: PisaTheme.secondary)).lineLimit(1)
                        }
                    }
                    Spacer(minLength: 0)
                }
                .frame(minHeight: 48)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(!playback.canPlay(track))

            if showsFavorite {
                TrackFavoriteButton(track: track)
            }
            TrackRowMenu(
                track: track,
                queue: queue,
                queueTitle: queueTitle,
                options: menuOptions,
                extraActions: extraMenuActions
            )
        }
        .padding(.vertical, 3)
    }
}

struct TrackFavoriteButton: View {
    let track: TrackSummary
    @Environment(PlaybackStore.self) private var playback

    private var isFavorite: Bool { playback.isFavorite(track) }

    var body: some View {
        Button {
            playback.toggleFavorite(track)
        } label: {
            PisaIcon(isFavorite ? "heart.fill" : "heart", size: 23)
                .foregroundStyle(isFavorite ? FeatureTone.rose.accent : PisaTheme.secondary)
                .frame(width: 36, height: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(isFavorite ? "取消收藏" : "收藏")
        .disabled(!playback.canToggleFavorite(track))
    }
}

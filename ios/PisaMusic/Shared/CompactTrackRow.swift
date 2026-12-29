import SwiftUI

struct CompactTrackRow: View {
    let track: TrackSummary
    let queue: [TrackSummary]
    var selection: Binding<Bool>? = nil
    var queueTitle: String? = nil
    @Environment(PlaybackStore.self) private var playback

    var body: some View {
        let state = TrackPlaybackState(isCurrent: playback.currentTrack?.id == track.id, isPlaying: playback.isPlaying)
        HStack(spacing: 3) {
            Button {
                if let selection {
                    selection.wrappedValue.toggle()
                } else {
                    playback.play(track, queue: queue, queueTitle: queueTitle)
                }
            } label: {
                HStack(spacing: 10) {
                    if let selection {
                        Image(systemName: selection.wrappedValue ? "checkmark.circle.fill" : "circle")
                            .font(.title3)
                            .foregroundStyle(selection.wrappedValue ? PisaTheme.brand : PisaTheme.tertiary)
                            .frame(width: 26)
                            .contentTransition(.symbolEffect(.replace))
                    }
                    TrackPlaybackArtwork(asset: track.artwork, cornerRadius: 7, state: state)
                        .frame(width: 40, height: 40)

                    VStack(alignment: .leading, spacing: 3) {
                        Text(track.title)
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(state.color(normal: PisaTheme.text))
                            .lineLimit(1)
                        HStack(spacing: 5) {
                            if let source = track.sourceTag {
                                TrackSourceBadge(text: source)
                            }
                            Text(track.artist)
                                .font(.caption)
                                .foregroundStyle(state.color(normal: PisaTheme.secondary))
                                .lineLimit(1)
                        }
                    }
                    Spacer(minLength: 0)
                }
                .frame(maxWidth: .infinity, minHeight: 56, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityAddTraits(selection?.wrappedValue == true ? .isSelected : [])

            if selection == nil {
                TrackFavoriteButton(track: track)
                TrackRowMenu(track: track, queue: queue, symbol: "ellipsis.vertical", queueTitle: queueTitle)
            }
        }
    }
}

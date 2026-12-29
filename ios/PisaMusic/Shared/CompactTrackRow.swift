import SwiftUI

struct CompactTrackRow: View {
    let track: TrackSummary
    let queue: [TrackSummary]
    var selection: Binding<Bool>? = nil
    var queueTitle: String? = nil
    @Environment(PlaybackStore.self) private var playback

    private var isCurrent: Bool { playback.currentTrack?.id == track.id }

    var body: some View {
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
                    MusicArtworkView(asset: track.artwork, cornerRadius: 7)
                        .frame(width: 40, height: 40)
                        .overlay {
                            if isCurrent {
                                RoundedRectangle(cornerRadius: 7)
                                    .fill(.black.opacity(0.38))
                                PisaIcon(playback.isPlaying ? "waveform" : "pause.fill", size: 21)
                                    .foregroundStyle(.white)
                            }
                        }

                    VStack(alignment: .leading, spacing: 3) {
                        Text(track.title)
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(isCurrent ? PisaTheme.brand : PisaTheme.text)
                            .lineLimit(1)
                        HStack(spacing: 5) {
                            if let source = track.sourceTag {
                                TrackSourceBadge(text: source)
                            }
                            Text(track.artist)
                                .font(.caption)
                                .foregroundStyle(PisaTheme.secondary)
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

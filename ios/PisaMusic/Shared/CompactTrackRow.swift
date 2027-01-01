import SwiftUI

struct CompactTrackRow: View {
    let track: TrackSummary
    let queue: [TrackSummary]
    var selection: Binding<Bool>? = nil
    var queueTitle: String? = nil
    var librarySource: String? = nil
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
                    TrackPlaybackArtwork(asset: track.artwork, cornerRadius: 7, state: state, remoteURL: track.remoteArtworkURL, reference: track.artworkReference)
                        .frame(width: librarySource == nil ? 40 : 46, height: librarySource == nil ? 40 : 46)

                    VStack(alignment: .leading, spacing: 3) {
                        Text(track.title)
                            .font(.subheadline.weight(librarySource == nil ? .medium : .semibold))
                            .foregroundStyle(state.color(normal: PisaTheme.text))
                            .lineLimit(1)
                        HStack(spacing: 5) {
                            if let source = librarySource ?? track.sourceTag {
                                TrackSourceBadge(text: source, source: track.syncSource.flatMap(MusicSource.init(rawValue:)), isActive: track.playable != false)
                            }
                            if librarySource != nil {
                                Text(track.qualityLabel)
                                    .font(.system(size: 9, weight: .semibold))
                                    .foregroundStyle(PisaTheme.secondary)
                                    .padding(.horizontal, 4)
                                    .padding(.vertical, 2)
                                    .background(PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 3))
                                    .lineLimit(1)
                                if librarySource == "L", !track.lyrics.isEmpty {
                                    TrackSourceBadge(text: "词")
                                }
                            }
                            Text(track.artist)
                                .font(.caption)
                                .foregroundStyle(state.color(normal: PisaTheme.secondary))
                                .lineLimit(1)
                        }
                    }
                    Spacer(minLength: 0)
                }
                .frame(maxWidth: .infinity, minHeight: librarySource == nil ? 56 : 60, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityAddTraits(selection?.wrappedValue == true ? .isSelected : [])

            if selection == nil {
                if librarySource == nil {
                    TrackFavoriteButton(track: track)
                }
                TrackRowMenu(track: track, queue: queue, symbol: "ellipsis.vertical", queueTitle: queueTitle,
                             showsFavoriteAction: librarySource != nil)
            }
        }
    }
}

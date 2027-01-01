import SwiftUI

struct LibraryPlaylistItem: View {
    let collection: MusicCollectionSummary
    let displayMode: LibraryPlaylistDisplayMode
    let managing: Bool
    let selected: Bool
    let onActivate: () -> Void
    let onRemove: () -> Void

    var body: some View {
        if displayMode == .grid {
            VStack(alignment: .leading, spacing: 8) {
                ZStack(alignment: .bottomTrailing) {
                    Button(action: onActivate) {
                        cover
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(collection.title)
                    .accessibilityValue("\(collection.trackCount) 首")

                    itemControl
                        .foregroundStyle(.white)
                        .background(.black.opacity(0.25), in: Circle())
                        .padding(8)
                }

                Button(action: onActivate) {
                    metadata
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityHidden(true)
            }
        } else {
            HStack(spacing: 12) {
                Button(action: onActivate) {
                    HStack(spacing: 12) {
                        MusicArtworkView(asset: collection.artwork, cornerRadius: 12, remoteURL: collection.remoteArtworkURL, reference: collection.artworkReference)
                            .frame(width: 54, height: 54)
                        metadata
                        Spacer(minLength: 4)
                        Text("\(collection.trackCount) 首")
                            .font(.caption)
                            .foregroundStyle(PisaTheme.secondary)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                itemControl
                    .foregroundStyle(PisaTheme.secondary)
            }
            .padding(.vertical, 4)
        }
    }

    private var cover: some View {
        MusicArtworkView(asset: collection.artwork, cornerRadius: 16, remoteURL: collection.remoteArtworkURL, reference: collection.artworkReference)
            .overlay(alignment: .bottom) {
                LinearGradient(colors: [.clear, .black.opacity(0.5)], startPoint: .top, endPoint: .bottom)
                    .frame(height: 58)
                    .clipShape(UnevenRoundedRectangle(bottomLeadingRadius: 16, bottomTrailingRadius: 16))
            }
            .overlay(alignment: .bottomLeading) {
                Text("\(collection.trackCount) 首")
                    .font(.caption.weight(.semibold))
                    .monospacedDigit()
                    .foregroundStyle(.white)
                    .padding(.leading, 10)
                    .padding(.bottom, 10)
            }
            .overlay {
                if managing && selected {
                    RoundedRectangle(cornerRadius: 16)
                        .strokeBorder(PisaTheme.brand, lineWidth: 3)
                }
            }
    }

    private var metadata: some View {
        VStack(alignment: .leading, spacing: 5) {
            Text(collection.title)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(PisaTheme.text)
                .lineLimit(1)
            Text(collection.subtitle)
                .font(.caption)
                .foregroundStyle(PisaTheme.secondary)
                .lineLimit(1)
        }
    }

    @ViewBuilder
    private var itemControl: some View {
        if managing {
            Button(action: onActivate) {
                Image(systemName: selected ? "checkmark.circle.fill" : "circle")
                    .font(.system(size: 23, weight: .medium))
                    .foregroundStyle(selected ? PisaTheme.brand : Color.white)
                    .frame(width: 36, height: 36)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(selected ? "取消选择\(collection.title)" : "选择\(collection.title)")
        } else {
            Menu {
                Button("打开歌单", action: onActivate)
                Button("移除歌单", role: .destructive, action: onRemove)
            } label: {
                PisaIcon("ellipsis.vertical", size: 20)
                    .frame(width: 36, height: 36)
            }
            .accessibilityLabel("\(collection.title)更多操作")
        }
    }
}

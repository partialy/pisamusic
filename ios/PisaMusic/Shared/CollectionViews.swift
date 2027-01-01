import SwiftUI

struct CollectionTile: View {
    let collection: MusicCollectionSummary

    var body: some View {
        AppRouteLink(route: AppRoute.collection(collection)) {
            VStack(alignment: .leading, spacing: 7) {
                MusicArtworkView(asset: collection.artwork, cornerRadius: 16, remoteURL: collection.remoteArtworkURL, reference: collection.artworkReference)
                Text(collection.title)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(PisaTheme.text)
                    .lineLimit(2)
                Text("\(collection.trackCount) 首")
                    .font(.caption2)
                    .foregroundStyle(PisaTheme.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .buttonStyle(.plain)
    }
}

struct CollectionGrid: View {
    let collections: [MusicCollectionSummary]
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        LazyVGrid(columns: [
            GridItem(dynamicTypeSize.isAccessibilitySize ? .flexible() : .adaptive(minimum: 104), spacing: 12)
        ], alignment: .leading, spacing: 16) {
            ForEach(collections) { collection in
                CollectionTile(collection: collection)
            }
        }
    }
}

struct CollectionRow: View {
    let collection: MusicCollectionSummary

    var body: some View {
        AppRouteLink(route: AppRoute.collection(collection)) {
            HStack(spacing: 12) {
                MusicArtworkView(asset: collection.artwork, cornerRadius: 12, remoteURL: collection.remoteArtworkURL, reference: collection.artworkReference)
                    .frame(width: 48, height: 48)
                VStack(alignment: .leading, spacing: 4) {
                    Text(collection.title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(PisaTheme.text)
                        .lineLimit(1)
                    Text(collection.subtitle)
                        .font(.caption)
                        .foregroundStyle(PisaTheme.secondary)
                        .lineLimit(1)
                }
                Spacer()
                PisaIcon("chevron.right", size: 17)
                    .foregroundStyle(PisaTheme.tertiary)
            }
            .frame(minHeight: 52)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

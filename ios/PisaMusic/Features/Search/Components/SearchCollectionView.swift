import SwiftUI

struct SearchCollectionView: View {
    let summary: MusicCollectionSummary
    let repository: any MusicSearchLoading
    var onClose: (() -> Void)?
    var loadReference: MusicCollectionReference? = nil
    @State private var resource = CatalogResource<CatalogTrackPage>()

    var body: some View {
        let target = loadReference ?? summary.reference
        PagedMusicCollectionView(summary: summary, resource: resource, onClose: onClose, load: { force in
            await resource.load(force: force) { try await repository.collectionTracks(target, offset: 0) }
        }, loadNext: {
            await resource.loadNext { try await repository.collectionTracks(target, offset: $0) }
        })
    }
}

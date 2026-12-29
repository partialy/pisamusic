import SwiftUI

struct PlaylistDirectoryView: View {
    let title: String
    let collections: [MusicCollectionSummary]

    var body: some View {
        DashboardScroll {
            CollectionGrid(collections: collections)
        }
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(.hidden, for: .navigationBar)
    }
}

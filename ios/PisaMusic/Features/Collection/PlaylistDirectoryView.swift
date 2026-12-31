import SwiftUI

struct PlaylistDirectoryView: View {
    let title: String
    let collections: [MusicCollectionSummary]
    var onClose: (() -> Void)? = nil

    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var scrollOffset: CGFloat = 0

    var body: some View {
        ScrollViewReader { reader in
            PisaDetailScroll(maximumTrackedOffset: 88, onOffsetChange: { scrollOffset = $0 }) {
                CollectionGrid(collections: collections)
                    .padding(.horizontal, sizeClass == .regular ? 28 : 16)
                    .padding(.top, 12)
                    .id("detail.directory.top")
            }
            .background { AmbientBackdrop() }
            .pisaDetailNavigation(
                title: title,
                chrome: .scrolling(offset: scrollOffset),
                onClose: onClose,
                onTitleTap: {
                    withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.24)) {
                        reader.scrollTo("detail.directory.top", anchor: .top)
                    }
                }
            )
        }
    }
}

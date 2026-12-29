import SwiftUI

@main
struct PisaMusicApp: App {
    @State private var playback: PlaybackStore
    @AppStorage(AppAppearance.storageKey) private var appearance: AppAppearance = .system
    private let catalog: any MusicCatalogRepository

    init() {
        let catalog = MockMusicCatalog()
        self.catalog = catalog
        _playback = State(initialValue: PlaybackStore.mock(tracks: catalog.home.tracks, persistsQueueHistory: true))
    }

    var body: some Scene {
        WindowGroup {
            ContentView(catalog: catalog)
                .environment(playback)
                .preferredColorScheme(appearance.colorScheme)
        }
    }
}

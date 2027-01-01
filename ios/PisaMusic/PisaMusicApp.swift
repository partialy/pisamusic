import SwiftUI

@main
struct PisaMusicApp: App {
    @State private var playback: PlaybackStore
    @AppStorage(AppAppearance.storageKey) private var appearance: AppAppearance = .system
    private let catalog: any MusicCatalogRepository

    init() {
        let catalog = MockMusicCatalog()
        self.catalog = catalog
        #if DEBUG
        if PreviewLaunchTarget.selected != nil { _playback = State(initialValue: PlaybackStore.mock(tracks: catalog.home.tracks)); return }
        #endif
        let services = PisaNetworkServices.shared
        _playback = State(initialValue: PlaybackStore(service: NativePlaybackService(resolver: services.playback, environment: services.environment, lyrics: services.lyrics)))
    }

    var body: some Scene {
        WindowGroup {
            ContentView(catalog: catalog)
                .environment(playback)
                .preferredColorScheme(appearance.colorScheme)
        }
    }
}

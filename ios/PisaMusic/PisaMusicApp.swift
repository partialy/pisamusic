import SwiftUI

@main
struct PisaMusicApp: App {
    @State private var playback: PlaybackStore
    @AppStorage(AppAppearance.storageKey) private var appearance: AppAppearance = .system
    private let catalog: any MusicCatalogRepository
    private let homeRepository: HomeCatalogRepository?

    init() {
        let catalog = MockMusicCatalog()
        self.catalog = catalog
        #if DEBUG
        if PreviewLaunchTarget.selected != nil {
            homeRepository = nil
            _playback = State(initialValue: PlaybackStore.mock(tracks: catalog.home.tracks))
            return
        }
        #endif
        let services = PisaNetworkServices.shared
        homeRepository = services.home
        _playback = State(initialValue: PlaybackStore(service: NativePlaybackService(resolver: services.playback, environment: services.environment, lyrics: services.lyrics)))
    }

    var body: some Scene {
        WindowGroup {
            ContentView(catalog: catalog, homeRepository: homeRepository)
                .environment(playback)
                .preferredColorScheme(appearance.colorScheme)
        }
    }
}

import SwiftUI

@main
struct PisaMusicApp: App {
    @State private var playback: PlaybackStore
    @State private var localMusic: LocalMusicStore
    @AppStorage(AppAppearance.storageKey) private var appearance: AppAppearance = .system
    private let catalog: any MusicCatalogRepository
    private let homeRepository: HomeCatalogRepository?
    private let searchRepository: MusicSearchRepository?

    init() {
        let catalog = MockMusicCatalog()
        self.catalog = catalog
        #if DEBUG
        if PreviewLaunchTarget.selected != nil {
            homeRepository = nil
            searchRepository = nil
            _localMusic = State(initialValue: LocalMusicStore(library: catalog.library))
            _playback = State(initialValue: PlaybackStore.mock(tracks: catalog.home.tracks))
            return
        }
        #endif
        let services = PisaNetworkServices.shared
        homeRepository = services.home
        searchRepository = services.search
        _localMusic = State(initialValue: LocalMusicStore(library: catalog.library, repository: LocalMusicLibrary()))
        _playback = State(initialValue: PlaybackStore(service: NativePlaybackService(resolver: services.playback, environment: services.environment, lyrics: services.lyrics), qualityRepository: services.qualities))
    }

    var body: some Scene {
        WindowGroup {
            ContentView(catalog: catalog, homeRepository: homeRepository, searchRepository: searchRepository, localMusicStore: localMusic)
                .environment(playback)
                .preferredColorScheme(appearance.colorScheme)
        }
    }
}

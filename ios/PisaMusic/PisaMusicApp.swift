import SwiftUI

@main
struct PisaMusicApp: App {
    @State private var playback: PlaybackStore
    @State private var localPlaylists: LibraryPlaylistStore
    @State private var localMusic: LocalMusicStore
    @StoredPreference(PreferenceKeys.appearance) private var appearance
    private let account: AccountSessionStore?
    private let catalog: any MusicCatalogRepository
    private let bootstrapStore: AppBootstrapStore?
    private let homeRepository: HomeCatalogRepository?
    private let cloudRepository: CloudMusicRepository?
    private let searchRepository: MusicSearchRepository?

    init() {
        let catalog = MockMusicCatalog()
        self.catalog = catalog
        #if DEBUG
        if PreviewLaunchTarget.selected != nil {
            account = nil
            bootstrapStore = nil
            homeRepository = nil
            cloudRepository = nil
            searchRepository = nil
            _localPlaylists = State(initialValue: LibraryPlaylistStore())
            _localMusic = State(initialValue: LocalMusicStore(library: catalog.library))
            _playback = State(initialValue: PlaybackStore.mock(tracks: catalog.home.tracks))
            return
        }
        #endif
        let services = PisaNetworkServices.shared
        let account = AccountSessionStore(demoProfile: catalog.library.profile, services: services)
        self.account = account
        services.bootstrap.bind(account)
        bootstrapStore = services.bootstrap
        homeRepository = services.home
        cloudRepository = services.cloudMusic
        searchRepository = services.search
        _localPlaylists = State(initialValue: LibraryPlaylistStore(database: .init()))
        _localMusic = State(initialValue: LocalMusicStore(library: catalog.library, repository: LocalMusicLibrary()))
        _playback = State(initialValue: PlaybackStore(service: NativePlaybackService(resolver: services.playback, environment: services.environment, lyrics: services.lyrics, initialIdentity: account.playbackIdentity), qualityRepository: services.qualities, bootstrapStore: services.bootstrap))
    }

    var body: some Scene {
        WindowGroup {
            ContentView(catalog: catalog, bootstrapStore: bootstrapStore, homeRepository: homeRepository, cloudRepository: cloudRepository, searchRepository: searchRepository, localMusicStore: localMusic, libraryPlaylistStore: localPlaylists, account: account)
                .environment(playback)
                .preferredColorScheme(appearance.colorScheme)
        }
    }
}

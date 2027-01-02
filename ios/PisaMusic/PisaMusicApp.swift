import SwiftUI

@main
struct PisaMusicApp: App {
    @State private var playback: PlaybackStore
    @State private var localPlaylists: LibraryPlaylistStore
    @State private var localMusic: LocalMusicStore
    @State private var downloadManager: DownloadManager?
    @State private var dialogs = AppDialogQueue()
    @State private var thirdPartyAccounts: ThirdPartyAccountStore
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
            _thirdPartyAccounts = State(initialValue: ThirdPartyAccountStore())
            _localPlaylists = State(initialValue: LibraryPlaylistStore())
            _localMusic = State(initialValue: LocalMusicStore(library: catalog.library))
            _playback = State(initialValue: PlaybackStore.mock(tracks: catalog.home.tracks))
            return
        }
        #endif
        let services = PisaNetworkServices.shared
        let account = AccountSessionStore(demoProfile: catalog.library.profile, services: services)
        self.account = account
        let thirdPartyAccounts = ThirdPartyAccountStore(mock: false, services: services, account: account)
        _thirdPartyAccounts = State(initialValue: thirdPartyAccounts)
        account.onIdentityChange = { [weak thirdPartyAccounts] in thirdPartyAccounts?.accountDidChange() }
        services.bootstrap.bind(account)
        bootstrapStore = services.bootstrap
        homeRepository = services.home
        cloudRepository = services.cloudMusic
        searchRepository = services.search
        _localPlaylists = State(initialValue: LibraryPlaylistStore(database: .init()))
        let localMusicStore = LocalMusicStore(library: catalog.library, repository: LocalMusicLibrary())
        _localMusic = State(initialValue: localMusicStore)
        _downloadManager = State(initialValue: DownloadManager(
            api: services.downloads,
            database: .shared,
            environment: services.environment,
            bootstrapStore: services.bootstrap,
            lyrics: services.lyrics,
            account: account,
            localMusic: localMusicStore,
            qualityRepository: services.qualities
        ))
        _playback = State(initialValue: PlaybackStore(service: NativePlaybackService(resolver: services.playback, environment: services.environment, lyrics: services.lyrics, initialIdentity: account.playbackIdentity), qualityRepository: services.qualities, bootstrapStore: services.bootstrap))
    }

    var body: some Scene {
        WindowGroup {
            ContentView(catalog: catalog, bootstrapStore: bootstrapStore, homeRepository: homeRepository, cloudRepository: cloudRepository, searchRepository: searchRepository, localMusicStore: localMusic, libraryPlaylistStore: localPlaylists, downloadManager: downloadManager, account: account, thirdPartyAccounts: thirdPartyAccounts)
                .environment(playback)
                .environment(dialogs)
                .preferredColorScheme(appearance.colorScheme)
        }
    }
}

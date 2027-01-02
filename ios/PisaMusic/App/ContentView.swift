import SwiftUI
import UIKit

extension EnvironmentValues {
    @Entry var cloudMusicStore: CloudMusicStore? = nil
    @Entry var usesSearchTab = false
    @Entry var dockScrollMargin: CGFloat = 76
    @Entry var bootstrapStore: AppBootstrapStore? = nil
    @Entry var homeCatalog: HomeCatalogStore? = nil
    @Entry var searchRepository: (any MusicSearchLoading)? = nil
    @Entry var openAccount: () -> Void = {}
    @Entry var openAccountFeature: (AccountFeature) -> Void = { _ in }
}

struct ContentView: View {
    let catalog: any MusicCatalogRepository
    private let bootstrapStore: AppBootstrapStore?
    private let searchRepository: (any MusicSearchLoading)?
    @State private var router = AppRouter()
    @State private var presentation = PlayerPresentationCoordinator(
        style: UIDevice.current.userInterfaceIdiom == .pad ? .slide : .jelly
    )
    @State private var homeCatalog: HomeCatalogStore?
    @State private var cloudMusic: CloudMusicStore?
    @State private var searchHistory = SearchHistoryStore()
    @State private var collectionFavorites = CollectionFavoritesStore()
    @State private var libraryPlaylists: LibraryPlaylistStore
    @State private var localMusic: LocalMusicStore
    @State private var rootSidebar: RootSidebarStore
    @State private var accountSession: AccountSessionStore
    @State private var accountLibrary: AccountLibraryStore
    @Environment(PlaybackStore.self) private var playback
    @Environment(AppDialogQueue.self) private var sharedDialogs: AppDialogQueue?
    @State private var redemption = RedemptionStore()
    @State private var thirdPartyAccounts: ThirdPartyAccountStore
    @State private var cardNotifications = PisaCardNotificationCenter()
    @State private var message: PisaMessage?
    @State private var contactAuthor = ContactAuthorStore()
    @State private var previewDialogs = AppDialogQueue()
    @State private var pendingQuotaLogin = false
    @State private var startupAgreement: StartupAgreement?
    @State private var startupAgreementVisible = false
    @State private var trackDetail: TrackDetailPresentation?
    @State private var addTracks: AddTracksRequest?
    @State private var downloadRequest: DownloadRequest?
    @State private var largeDownloadDialog: PisaDialog?
    @State private var downloadManager: DownloadManager?
    @State private var tabSearch: SearchViewModel
    @StoredPreference(PreferenceKeys.phonePreviewEnabled) private var phonePreviewEnabled
    #if DEBUG
    @State private var appliedPreviewTarget = false
    #endif
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.scenePhase) private var scenePhase

    init(catalog: any MusicCatalogRepository, bootstrapStore: AppBootstrapStore? = nil, homeRepository: (any HomeCatalogLoading)? = nil, cloudRepository: CloudMusicRepository? = nil, searchRepository: (any MusicSearchLoading)? = nil, localMusicStore: LocalMusicStore? = nil, libraryPlaylistStore: LibraryPlaylistStore? = nil, downloadManager: DownloadManager? = nil, account: AccountSessionStore? = nil) {
        self.catalog = catalog
        self.bootstrapStore = bootstrapStore
        self.searchRepository = searchRepository
        _cloudMusic = State(initialValue: cloudRepository.map { CloudMusicStore(repository: $0) })
        _homeCatalog = State(initialValue: homeRepository.map { HomeCatalogStore(repository: $0) })
        _rootSidebar = State(initialValue: RootSidebarStore(mock: bootstrapStore == nil))
        let account = account ?? AccountSessionStore(demoProfile: catalog.library.profile)
        _accountSession = State(initialValue: account)
        _accountLibrary = State(initialValue: AccountLibraryStore(account: account))
        _thirdPartyAccounts = State(initialValue: ThirdPartyAccountStore(mock: bootstrapStore == nil, services: account.services, initialAccountID: account.userID))
        _searchHistory = State(initialValue: SearchHistoryStore(persistent: searchRepository != nil))
        _tabSearch = State(initialValue: SearchViewModel(catalog: catalog, repository: searchRepository))
        _libraryPlaylists = State(initialValue: libraryPlaylistStore ?? LibraryPlaylistStore())
        _localMusic = State(initialValue: localMusicStore ?? LocalMusicStore(library: catalog.library))
        _downloadManager = State(initialValue: downloadManager)
    }

    private var isPhonePreviewActive: Bool {
        UIDevice.current.userInterfaceIdiom == .pad && phonePreviewEnabled
    }

    private var usesCompactDockLayout: Bool {
        isPhonePreviewActive || UIDevice.current.userInterfaceIdiom == .phone || sizeClass == .compact
    }

    private var dialogs: AppDialogQueue { sharedDialogs ?? previewDialogs }

    private var canShowQueuedDialog: Bool {
        bootstrapStore?.pendingAgreement == nil && startupAgreement == nil && !startupAgreementVisible &&
            router.accountCard == nil && addTracks == nil && trackDetail == nil && downloadRequest == nil &&
            downloadManager?.quotaAlert == nil && largeDownloadDialog == nil
    }

    private var canShowStartupAnnouncement: Bool {
        canShowQueuedDialog &&
            router.selectedTab == .home && router.activeRoute == nil && router.detailDrawerRoute == nil &&
            !router.settingsPresented && !router.contactAuthorPresented &&
            !presentation.isActive && !presentation.isTransitioning
    }

    private var canOpenQuotaLogin: Bool {
        pendingQuotaLogin && scenePhase == .active && !accountSession.hasRealSession &&
            !presentation.isActive && !presentation.isTransitioning && canShowQueuedDialog
    }

    private var navigationContent: some View {
        @Bindable var router = router
        return PhoneLayoutPreviewHost(enabled: isPhonePreviewActive, onExit: {
            phonePreviewEnabled = false
        }) {
            PlayerPresentationHost {
                AppNavigationPresentationHost(catalog: catalog, compact: usesCompactDockLayout, tabSearch: tabSearch)
            }
            .pisaCardNotifications(cardNotifications)
            .pisaToast($message, identifier: "app.message", duration: 2.8)
        }
        .sheet(item: $router.accountCard) { card in
            accountCardContent(card)
        }
        .environment(\.dockScrollMargin, usesCompactDockLayout || router.hidesMiniPlayer ? 0 : MiniPlayerLayout.scrollMargin)
        .environment(\.usesSearchTab, !usesCompactDockLayout)
        .environment(\.openAccount, openAccount)
        .environment(\.openAccountFeature, openAccountFeature)
        .environment(\.isPhoneLayoutPreview, isPhonePreviewActive)
        .environment(\.bootstrapStore, bootstrapStore)
        .environment(\.homeCatalog, homeCatalog)
        .environment(\.cloudMusicStore, cloudMusic)
        .environment(\.searchRepository, searchRepository)
        .environment(\.postMessage, { message = $0 })
        .environment(\.openTrackDetail, { trackDetail = $0 })
        .environment(\.openAddTracks, { addTracks = $0 })
        .environment(\.openDownload, { handleDownloadRequest($0) })
        .environment(downloadManager)
        .environment(router)
        .environment(presentation)
        .environment(searchHistory)
        .environment(collectionFavorites)
        .environment(libraryPlaylists)
        .environment(localMusic)
        .environment(rootSidebar)
        .environment(accountSession)
        .environment(accountLibrary)
        .environment(redemption)
        .environment(thirdPartyAccounts)
        .environment(cardNotifications)
        .environment(contactAuthor)
    }

    private var modalContent: some View {
        navigationContent
        .sheet(item: $startupAgreement, onDismiss: { startupAgreementVisible = false }) { agreement in
            NavigationStack {
                ScrollView {
                    Text(agreement.content)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding()
                }
                .navigationTitle(agreement.title.isEmpty ? "用户协议" : agreement.title)
                .toolbar {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("同意") {
                            bootstrapStore?.acceptAgreement()
                            startupAgreement = nil
                        }
                    }
                }
            }
            .onAppear { startupAgreementVisible = true }
            .interactiveDismissDisabled()
        }
        .onChange(of: bootstrapStore?.pendingAgreement, initial: true) { _, agreement in
            startupAgreement = agreement
        }
        .sheet(item: $addTracks) { request in
            PisaModal(size: .compact, phoneDetents: [.medium, .large], tabletIdealHeight: 460) {
                AddTracksSheet(request: request)
                    .environment(playback)
                    .environment(libraryPlaylists)
                    .environment(accountLibrary)
                    .environment(\.postMessage, { message = $0 })
            }
        }
        .sheet(item: $downloadRequest) { request in
            if let downloadManager {
                PisaModal(size: .compact, phoneDetents: [.medium, .large], tabletIdealHeight: 480) {
                    DownloadRequestSheet(
                        request: request,
                        onLogin: { openAccount() },
                        onRedeem: { openAccountFeature(.redemption) }
                    )
                    .environment(downloadManager)
                    .environment(\.bootstrapStore, bootstrapStore)
                    .environment(\.postMessage, { message = $0 })
                }
            }
        }
        .sheet(item: Binding(
            get: { downloadManager?.quotaAlert },
            set: { downloadManager?.quotaAlert = $0 }
        )) { quotaPresentation in
            PisaModal(size: .compact, phoneDetents: [.medium], tabletIdealHeight: 380) {
                DownloadQuotaSheet(
                    presentation: quotaPresentation,
                    onDismiss: { downloadManager?.quotaAlert = nil },
                    onLogin: {
                        if presentation.isActive { presentation.dismiss() }
                        openAccount()
                    },
                    onRedeem: {
                        if presentation.isActive { presentation.dismiss() }
                        openAccountFeature(.redemption)
                    }
                )
            }
        }
        .pisaDialog($largeDownloadDialog)
        .sheet(item: $trackDetail) { detail in
            PisaModal(size: .compact, phoneDetents: [.medium, .large], tabletIdealHeight: 440) {
                TrackDetailContent(track: detail.track, contextSource: detail.contextSource)
            }
        }
    }

    private var queuedDialogHost: some View {
        AppDialogHost(queue: dialogs, isSceneActive: scenePhase == .active,
                      allowsAnnouncement: canShowStartupAnnouncement,
                      allowsQuota: canShowQueuedDialog && !accountSession.hasRealSession && !pendingQuotaLogin,
                      isGuest: !accountSession.hasRealSession, makeDialog: makeQueuedDialog)
            .frame(width: 0, height: 0)
            .accessibilityHidden(true)
    }

    var body: some View {
        modalContent
        .background {
            queuedDialogHost
        }
        .onChange(of: bootstrapStore?.startupSnapshot, initial: true) { _, snapshot in
            if bootstrapStore != nil { rootSidebar.applyStartup(snapshot) }
        }
        .onChange(of: bootstrapStore?.startupAnnouncement, initial: true) { _, announcement in
            dialogs.updateAnnouncement(announcement)
        }
        .onChange(of: accountSession.hasRealSession ? nil : playback.guestPlaybackQuota, initial: true) { _, _ in
            dialogs.updateGuestQuota(accountSession.hasRealSession ? nil : playback.guestPlaybackQuota)
        }
        .onChange(of: canOpenQuotaLogin) { _, canOpen in
            guard canOpen else { return }
            pendingQuotaLogin = false
            openAccount()
        }
        .onChange(of: bootstrapStore?.lastError?.localizedDescription) { _, _ in
            if let error = bootstrapStore?.lastError as? APIError, error.blocksStartup {
                cardNotifications.post(.init(title: "启动提示", message: error.localizedDescription, tone: .error, duration: nil))
            }
        }
        .task { await localMusic.restore() }
        .task { await libraryPlaylists.restore() }
        .task {
            if let downloadManager {
                downloadManager.setMessageHandler { message = $0 }
                await downloadManager.restore()
            }
        }
        .task {
            bootstrapStore?.bind(accountSession)
            await bootstrapStore?.load()
            await accountSession.restore()
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active {
                Task { await bootstrapStore?.refreshIfStale() }
            }
        }
        .onChange(of: accountSession.hasRealSession) { _, signedIn in
            if signedIn { pendingQuotaLogin = false }
        }
        .task(id: accountSession.identityGeneration) {
            thirdPartyAccounts.configureAccountScope(userID: accountSession.userID)
            downloadManager?.accountDidChange()
            playback.configureAccountLibrary(accountLibrary, playbackFeedback: { text, success in
                message = .init(text, tone: success ? .info : .error)
            }) { text, success in
                message = .init(text, tone: success ? .success : .error)
            }
            await bootstrapStore?.refreshForIdentity()
            await accountLibrary.refresh()
        }
        .onChange(of: isPhonePreviewActive, initial: true) { _, preview in
            presentation.configure(style: UIDevice.current.userInterfaceIdiom == .pad && !preview ? .slide : .jelly)
        }
        #if DEBUG
        .task {
            guard !appliedPreviewTarget else { return }
            appliedPreviewTarget = true
            if UIDevice.current.userInterfaceIdiom == .pad,
               ProcessInfo.processInfo.arguments.contains("--preview-phone-layout") {
                phonePreviewEnabled = true
                presentation.configure(style: .jelly)
            }
            guard let target = PreviewLaunchTarget.selected else { return }
            switch target {
            case .library: router.select(.library)
            case .search: openPreviewSearch()
            case .searchResults: openPreviewSearch("晨间")
            case .player: presentation.present()
            case .radio: router.select(.radio)
            case .discover: router.select(.discover)
            case .settings: router.open(.settings)
            case .redemption:
                accountSession.signInPreview()
                router.select(.library)
                openAccountFeature(.redemption)
            case .thirdPartyAccounts:
                router.select(.library)
                openAccountFeature(.thirdPartyAccounts)
            case .localMusic, .cloud:
                router.select(.library)
                router.open(target == .cloud ? .cloud : .localMusic)
            case .contactAuthor:
                router.open(.sidebarFeature(.contactAuthor))
            case .playlist:
                if let playlist = catalog.home.playlists.first { router.open(.collection(playlist)) }
            }
        }
        #endif
    }

    private func makeQueuedDialog(_ item: AppDialogQueue.Item) -> PisaDialog {
        switch item {
        case .announcement(let announcement):
            return .init(title: "公告", message: announcement.text, confirmTitle: announcement.confirmText,
                         cancelTitle: nil, onDismiss: { bootstrapStore?.markAnnouncementRead(announcement.id) }, onConfirm: {})
        case .guestQuota(let failure):
            return .init(title: "播放次数已用完", message: failure.message, confirmTitle: "去登录",
                         cancelTitle: "取消", onConfirm: {
                             guard !accountSession.hasRealSession else { return }
                             pendingQuotaLogin = true
                             if presentation.isActive { presentation.dismiss() }
                         })
        }
    }

    private func openAccount() {
        if UIDevice.current.userInterfaceIdiom == .pad && !isPhonePreviewActive {
            router.accountCard = accountSession.isSignedIn ? .profile : .login
        } else {
            router.open(accountSession.isSignedIn ? .account : .login)
        }
    }

    private func openAccountFeature(_ feature: AccountFeature) {
        if feature == .redemption || (UIDevice.current.userInterfaceIdiom == .pad && !isPhonePreviewActive) {
            router.accountCard = .feature(feature)
        } else {
            router.open(.accountFeature(feature))
        }
    }

    private func handleDownloadRequest(_ tracks: [TrackSummary]) {
        guard !tracks.isEmpty else { return }
        guard downloadManager != nil else {
            message = .init("下载功能将在后续版本开放", tone: .info)
            return
        }
        let bootstrap = bootstrapStore?.configuration
        if tracks.count == 1, let single = tracks.first {
            if let blocked = SongDownloadPrecheck.blockedMessage(for: single, bootstrap: bootstrap) {
                message = .init(blocked, tone: .info)
                return
            }
            downloadRequest = .init(tracks: [single])
            return
        }
        // 批量下载：严格对齐 Android BatchDownloadPolicy
        guard let maxCount = BatchDownloadPolicy.maxCount(
            bootstrap: bootstrap,
            isLoggedIn: accountSession.hasRealSession,
            isValidVIP: accountSession.isValidVIP,
            vipLevel: accountSession.vipLevel
        ) else {
            message = .init(BatchDownloadPolicy.loginRequiredMessage, tone: .info)
            openAccount()
            return
        }
        let candidates = tracks.filter { SongDownloadPrecheck.blockedMessage(for: $0, bootstrap: bootstrap) == nil }
        guard !candidates.isEmpty else {
            message = .init("没有可下载的歌曲", tone: .info)
            return
        }
        if candidates.count > maxCount {
            message = .init(BatchDownloadPolicy.limitExceededMessage(maxCount), tone: .info)
            return
        }
        if candidates.count > BatchDownloadPolicy.largeBatchConfirmThreshold {
            largeDownloadDialog = .init(
                title: "批量下载",
                message: BatchDownloadPolicy.largeBatchConfirmMessage(candidates.count),
                confirmTitle: "继续",
                onConfirm: { downloadRequest = .init(tracks: candidates) }
            )
        } else {
            downloadRequest = .init(tracks: candidates)
        }
    }

    @ViewBuilder
    private func accountCardContent(_ card: AccountCard) -> some View {
        switch card {
        case .login:
            PisaModal { AccountAuthView() }
        case .profile:
            PisaModal { AccountProfileView(library: catalog.library, isCard: true) }
        case .feature(let feature):
            AccountFeatureSheet(feature: feature, library: catalog.library)
        }
    }

    #if DEBUG
    private func openPreviewSearch(_ query: String? = nil) {
        if usesCompactDockLayout {
            router.open(.search(initialQuery: query))
        } else {
            if let query { tabSearch.submit(query) }
            router.select(.search)
        }
    }
    #endif
}

#if DEBUG
#Preview("主界面 · 竖屏", traits: .portrait) {
    ContentView(catalog: MockMusicCatalog())
        .environment(PlaybackStore.mock())
}

#Preview("主界面 · 横屏", traits: .landscapeLeft) {
    ContentView(catalog: MockMusicCatalog())
        .environment(PlaybackStore.mock())
}

#Preview("首页内容 · 轻量") {
    @Previewable @State var router = AppRouter()
    let catalog = MockMusicCatalog()
    let account = AccountSessionStore(demoProfile: catalog.library.profile)

    TabNavigationStack(path: Binding(get: { router.homePath }, set: { router.homePath = $0 }), catalog: catalog) {
        HomeView(feed: catalog.home)
    }
    .environment(router)
    .environment(PlaybackStore.mock())
    .environment(PlayerPresentationCoordinator())
    .environment(SearchHistoryStore())
    .environment(CollectionFavoritesStore())
    .environment(LibraryPlaylistStore())
    .environment(LocalMusicStore(library: catalog.library))
    .environment(RootSidebarStore())
    .environment(account)
    .environment(AccountLibraryStore(account: account))
    .environment(PisaCardNotificationCenter())
    .environment(RedemptionStore())
    .environment(ThirdPartyAccountStore())
    .environment(\.openAccount, { router.open(.login) })
    .environment(\.openAccountFeature, { router.open(.accountFeature($0)) })
}

#Preview("搜索") {
    @Previewable @State var path: [AppRoute] = []
    let catalog = MockMusicCatalog()
    let account = AccountSessionStore(demoProfile: catalog.library.profile)

    TabNavigationStack(path: $path, catalog: catalog) {
        SearchView(catalog: catalog)
    }
    .environment(PlaybackStore.mock())
    .environment(SearchHistoryStore())
    .environment(CollectionFavoritesStore())
    .environment(LibraryPlaylistStore())
    .environment(LocalMusicStore(library: catalog.library))
    .environment(RootSidebarStore())
    .environment(account)
    .environment(AccountLibraryStore(account: account))
    .environment(PisaCardNotificationCenter())
    .environment(RedemptionStore())
    .environment(ThirdPartyAccountStore())
}

#Preview("搜索结果") {
    @Previewable @State var path: [AppRoute] = []
    let catalog = MockMusicCatalog()
    let account = AccountSessionStore(demoProfile: catalog.library.profile)

    TabNavigationStack(path: $path, catalog: catalog) {
        SearchView(catalog: catalog, initialQuery: "晨间")
    }
    .environment(PlaybackStore.mock())
    .environment(SearchHistoryStore())
    .environment(CollectionFavoritesStore())
    .environment(LibraryPlaylistStore())
    .environment(LocalMusicStore(library: catalog.library))
    .environment(RootSidebarStore())
    .environment(account)
    .environment(AccountLibraryStore(account: account))
    .environment(PisaCardNotificationCenter())
    .environment(RedemptionStore())
    .environment(ThirdPartyAccountStore())
}
#endif

import SwiftUI
import UIKit

struct HomeView: View {
    private struct LoadKey: Hashable {
        let section: HomeSection
        let routing: CatalogRoutingKey?
        let cloudIdentity: Int?
    }
    let feed: HomeRecommendationFeed
    @Environment(AppRouter.self) private var router
    @Environment(\.bootstrapStore) private var bootstrapStore
    @Environment(\.homeCatalog) private var homeCatalog
    @Environment(\.cloudMusicStore) private var cloudMusic
    @Environment(AccountSessionStore.self) private var account: AccountSessionStore?
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.isPhoneLayoutPreview) private var isPhoneLayoutPreview
    @ScaledMetric(relativeTo: .subheadline) private var segmentedControlWidth: CGFloat = 180
    @State private var viewportSize: CGSize = .zero

    private var routing: CatalogRoutingKey? { bootstrapStore?.catalogRoutingKey }
    private var needsStartup: Bool { bootstrapStore != nil && routing == nil }

    private var hasRoomForSections: Bool {
        viewportSize.width >= minimumInlineWindowWidth
    }

    private var sectionSelection: Binding<HomeSection> {
        Binding(get: { router.homeSection }, set: { router.homeSection = $0 })
    }

    private var minimumInlineWindowWidth: CGFloat {
        if horizontalSizeClass == .regular {
            // 为居中的主导航预留空间，左右两侧各自保留间距。
            return 360 + 2 * (segmentedControlWidth + 24)
        }
        if UIDevice.current.userInterfaceIdiom == .pad && !isPhoneLayoutPreview {
            // iPad 窄窗口还需要为窗口管理按钮预留空间。
            return segmentedControlWidth + 220
        }
        return segmentedControlWidth + 156
    }

    var body: some View {
        DashboardScroll(lazy: true) {
            switch router.homeSection {
            case .recommendation:
                HomeFocusCards()
                if needsStartup {
                    startupFeedback
                } else {
                    HomeRecommendationSections(feed: feed, viewportSize: viewportSize)
                }
            case .cloud:
                CloudMusicDashboard(store: cloudMusic, previewTracks: feed.cloudTracks,
                                    availableWidth: viewportSize.width - 2 * (horizontalSizeClass == .regular ? 28 : 16))
            case .playlists:
                DashboardSectionHeader(title: "精选歌单", tone: .violet)
                if needsStartup {
                    startupFeedback
                } else if let homeCatalog {
                    if let playlists = homeCatalog.playlists.value {
                        CollectionGrid(collections: playlists)
                    } else {
                        CatalogLoadFeedback(title: "精选歌单", failed: homeCatalog.playlists.failed) {
                            await homeCatalog.loadPlaylists(force: true)
                        }
                    }
                } else {
                    CollectionGrid(collections: feed.playlists)
                }
            }
        }
        .task(id: LoadKey(section: router.homeSection, routing: router.homeSection == .cloud ? nil : routing,
                           cloudIdentity: router.homeSection == .cloud ? account?.identityGeneration : nil)) {
            if router.homeSection != .cloud, let bootstrapStore, !bootstrapStore.isReady, bootstrapStore.lastError == nil {
                await bootstrapStore.load()
            }
            await loadSection()
        }
        .refreshable {
            await bootstrapStore?.load(force: true)
            await loadSection(force: true)
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active {
                Task {
                    await bootstrapStore?.refreshIfStale()
                    await loadSection()
                }
            }
        }
        .onGeometryChange(for: CGSize.self) { proxy in
            proxy.size
        } action: { size in
            viewportSize = size
        }
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(.hidden, for: .navigationBar)
        .toolbar {
            ToolbarItem(placement: .topBarLeading) {
                sectionControl
            }
            .sharedBackgroundVisibility(.hidden)
            RootToolbar()
        }
    }

    private func loadSection(force: Bool = false) async {
        guard !Task.isCancelled else { return }
        if router.homeSection == .cloud {
            await cloudMusic?.loadOverview(identity: account?.playbackIdentity ?? .init(), force: force)
            return
        }
        guard let homeCatalog else { return }
        homeCatalog.updateRouting(routing)
        guard !needsStartup else { return }
        switch router.homeSection {
        case .recommendation: await homeCatalog.loadRecommendations(force: force)
        case .playlists: await homeCatalog.loadPlaylists(force: force)
        case .cloud: break
        }
    }

    @ViewBuilder private var startupFeedback: some View {
        if let bootstrapStore, let error = bootstrapStore.lastError {
            VStack(spacing: 8) {
                Text(error.localizedDescription).font(.subheadline)
                Button("重新加载配置") {
                    Task {
                        await bootstrapStore.load(force: true)
                        if bootstrapStore.isReady { await loadSection() }
                    }
                }
                .buttonStyle(.bordered)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 20)
        } else {
            ProgressView("正在初始化首页…").frame(maxWidth: .infinity, minHeight: 96)
        }
    }

    @ViewBuilder
    private var sectionControl: some View {
        if hasRoomForSections && !dynamicTypeSize.isAccessibilitySize {
            // ToolbarItem 的初次提议宽度可能比实际左侧空间小，按窗口量测选择固定宽度控件。
            SectionTabs(items: HomeSection.allCases, selection: sectionSelection)
                .frame(width: segmentedControlWidth)
                .fixedSize(horizontal: true, vertical: false)
                .accessibilityLabel("首页栏目")
        } else {
            sectionMenu
        }
    }

    private var sectionMenu: some View {
        Menu {
            Picker("首页栏目", selection: sectionSelection) {
                ForEach(HomeSection.allCases) { item in
                    Text(item.rawValue).tag(item)
                }
            }
        } label: {
            HStack(spacing: 5) {
                Text(router.homeSection.rawValue)
                    .font(.subheadline.weight(.semibold))
                    .lineLimit(1)
                PisaIcon("chevron.down", size: 14)
            }
            .fixedSize(horizontal: true, vertical: false)
        }
        .accessibilityLabel("首页栏目")
        .accessibilityValue(router.homeSection.rawValue)
    }
}

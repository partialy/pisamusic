import SwiftUI
import UIKit

struct HomeView: View {
    let feed: HomeRecommendationFeed
    @Environment(AppRouter.self) private var router
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.isPhoneLayoutPreview) private var isPhoneLayoutPreview
    @ScaledMetric(relativeTo: .subheadline) private var segmentedControlWidth: CGFloat = 180
    @State private var viewportSize: CGSize = .zero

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
        DashboardScroll {
            switch router.homeSection {
            case .recommendation:
                HomeFocusCards()
                HomeRecommendationSections(feed: feed, viewportSize: viewportSize)
                VStack(alignment: .leading, spacing: 10) {
                    DashboardSectionHeader(title: "更多音乐")
                    FeatureGrid(routes: [.history, .favorites, .localMusic, .downloads])
                }
            case .cloud:
                FeatureCard(route: .cloud, subtitle: "\(feed.cloudTracks.count) 首云端歌曲", tone: .sky, prominent: true)
                DashboardSectionHeader(title: "云盘音乐")
                ForEach(feed.cloudTracks) { track in
                    TrackRow(track: track, queue: feed.cloudTracks, queueTitle: "音乐云盘")
                }
            case .playlists:
                DashboardSectionHeader(title: "精选歌单", tone: .violet)
                CollectionGrid(collections: feed.playlists)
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

    @ViewBuilder
    private var sectionControl: some View {
        if hasRoomForSections && !dynamicTypeSize.isAccessibilitySize {
            // ToolbarItem 的初次提议宽度可能比实际左侧空间小，按窗口量测选择固定宽度控件。
            SectionTabs(items: HomeSection.allCases, selection: sectionSelection)
                .frame(width: horizontalSizeClass == .regular ? segmentedControlWidth : nil)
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

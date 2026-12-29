import SwiftUI

struct HomeView: View {
    private enum Section: String, CaseIterable, Identifiable {
        case recommendation = "推荐"
        case cloud = "云盘"
        case playlists = "歌单"

        var id: Self { self }
    }

    let feed: HomeRecommendationFeed
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @ScaledMetric(relativeTo: .subheadline) private var segmentedControlWidth: CGFloat = 180
    @State private var section: Section = .recommendation
    @State private var hasRoomForSections = false

    private var minimumInlineWindowWidth: CGFloat {
        if horizontalSizeClass == .regular {
            // 为居中的主导航预留空间，左右两侧各自保留间距。
            return 360 + 2 * (segmentedControlWidth + 24)
        }
        return segmentedControlWidth + 156
    }

    var body: some View {
        let inlineThreshold = minimumInlineWindowWidth

        DashboardScroll {
            switch section {
            case .recommendation:
                HomeFocusCards()
                HomeRecommendationSections(feed: feed)
                VStack(alignment: .leading, spacing: 10) {
                    DashboardSectionHeader(title: "更多音乐")
                    FeatureGrid(routes: [.history, .favorites, .localMusic, .downloads])
                }
            case .cloud:
                FeatureCard(route: .cloud, subtitle: "\(feed.cloudTracks.count) 首云端歌曲", tone: .sky, prominent: true)
                DashboardSectionHeader(title: "云盘音乐")
                ForEach(feed.cloudTracks) { track in
                    TrackRow(track: track, queue: feed.cloudTracks)
                }
            case .playlists:
                DashboardSectionHeader(title: "精选歌单", tone: .violet)
                CollectionGrid(collections: feed.playlists)
            }
        }
        .onGeometryChange(for: Bool.self) { proxy in
            proxy.size.width >= inlineThreshold
        } action: { hasRoom in
            hasRoomForSections = hasRoom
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
            ViewThatFits(in: .horizontal) {
                SectionTabs(items: Section.allCases, selection: $section)
                    .frame(width: horizontalSizeClass == .regular ? segmentedControlWidth : nil)
                    .fixedSize(horizontal: true, vertical: false)
                    .accessibilityLabel("首页栏目")
                sectionMenu
            }
        } else {
            sectionMenu
        }
    }

    private var sectionMenu: some View {
        Menu {
            Picker("首页栏目", selection: $section) {
                ForEach(Section.allCases) { item in
                    Text(item.rawValue).tag(item)
                }
            }
        } label: {
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 5) {
                    Text(section.rawValue)
                        .font(.subheadline.weight(.semibold))
                    PisaIcon("chevron.down", size: 14)
                }
                .fixedSize(horizontal: true, vertical: false)
                PisaIcon("chevron.down", size: 20)
            }
        }
        .accessibilityLabel("首页栏目")
        .accessibilityValue(section.rawValue)
    }
}

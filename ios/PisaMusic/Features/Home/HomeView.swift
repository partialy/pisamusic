import SwiftUI

struct HomeView: View {
    private enum Section: String, CaseIterable, Identifiable {
        case recommendation = "推荐"
        case cloud = "云盘"
        case playlists = "歌单"

        var id: Self { self }
    }

    let feed: HomeRecommendationFeed
    @State private var section: Section = .recommendation

    var body: some View {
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
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(.hidden, for: .navigationBar)
        .toolbar {
            ToolbarItem(placement: .topBarLeading) {
                SectionTabs(items: Section.allCases, selection: $section)
                    .accessibilityLabel("首页栏目")
            }
            .sharedBackgroundVisibility(.hidden)
            RootToolbar()
        }
    }
}

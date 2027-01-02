import SwiftUI

/// 对照首页云盘的概览、操作入口和近期更新结构，按窗口宽度切换排布。
struct CloudMusicDashboard: View {
    let store: CloudMusicStore?
    let previewTracks: [TrackSummary]
    let availableWidth: CGFloat
    @Environment(AccountSessionStore.self) private var account: AccountSessionStore?
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.dynamicTypeSize) private var dynamicType

    private var isWide: Bool { availableWidth >= 720 && sizeClass == .regular && !dynamicType.isAccessibilitySize }
    private var identity: PlaybackIdentity { account?.playbackIdentity ?? .init() }
    private var overview: CloudMusicSummary? { store?.overview(for: identity) }

    var body: some View {
        if isWide {
            HStack(alignment: .top, spacing: 20) {
                VStack(alignment: .leading, spacing: 14) {
                    hero
                    entryCards
                }
                .frame(maxWidth: .infinity)
                recent
                    .frame(maxWidth: .infinity)
            }
        } else {
            hero
            entryCards
            recent
        }
    }

    private var hero: some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack(spacing: 12) {
                FeatureIcon(symbol: "icloud.fill", tone: .sky, size: 46)
                VStack(alignment: .leading, spacing: 5) {
                    Text("共享音乐空间").font(.title3.bold())
                    Text("发现与分享珍藏歌曲").font(.subheadline).foregroundStyle(PisaTheme.secondary)
                }
                Spacer(minLength: 0)
            }
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .top, spacing: 16) { stats }
                VStack(alignment: .leading, spacing: 10) { stats }
            }
        }
        .padding(18)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(FeatureTone.sky.surface, in: RoundedRectangle(cornerRadius: 22))
    }

    @ViewBuilder private var stats: some View {
        metric("歌曲总数", value: (overview?.total ?? store?.recent.value?.total ?? (store == nil ? previewTracks.count : nil)).map { $0.formatted() } ?? "—")
        metric("我的贡献", value: overview?.myContributions.formatted() ?? "—")
        metric("最近更新", value: latestUpdate)
    }

    private var latestUpdate: String {
        guard let timestamp = overview?.latestUpdatedAt, timestamp > 0 else { return "—" }
        return Date(timeIntervalSince1970: Double(timestamp) / 1000)
            .formatted(.dateTime.month(.abbreviated).day().locale(Locale(identifier: "zh_CN")))
    }

    private func metric(_ title: String, value: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(value).font(.headline.monospacedDigit()).foregroundStyle(FeatureTone.sky.accent)
            Text(title).font(.caption).foregroundStyle(PisaTheme.secondary)
        }
        .fixedSize(horizontal: true, vertical: false)
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }

    private var entryCards: some View {
        VStack(spacing: 8) {
            FeatureCard(route: .cloudMusicBrowse, subtitle: "按歌曲、歌手或专辑搜索", tone: .sky)
            FeatureCard(route: .cloudMusicSubmit, subtitle: "分享珍藏音乐", tone: .violet)
            FeatureCard(route: .cloudMusicHistory, subtitle: "查看审核进度", tone: .amber)
        }
    }

    private var recent: some View {
        let tracks = Array((store == nil ? previewTracks : store?.recent.value?.tracks ?? []).prefix(isWide ? 5 : 3))
        return VStack(alignment: .leading, spacing: 8) {
            DashboardSectionHeader(title: "最近更新", tone: .sky, destination: .cloudMusicBrowse, actionTitle: "查看全部")
            if let store, store.recent.value == nil {
                CatalogLoadFeedback(title: "最近更新", failed: store.recent.failed) {
                    await store.loadOverview(identity: identity, force: true)
                }
            } else if tracks.isEmpty {
                ContentUnavailableView("暂无云端歌曲", systemImage: "icloud")
            } else {
                ForEach(tracks) { track in
                    TrackRow(track: track, queue: tracks, showsFavorite: true, showsAlbum: false, queueTitle: "云盘最近更新")
                }
            }
        }
    }
}

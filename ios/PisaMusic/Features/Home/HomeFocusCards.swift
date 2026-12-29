import SwiftUI

struct HomeFocusCards: View {
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        if dynamicTypeSize.isAccessibilitySize {
            VStack(spacing: 9) {
                heroColumn()
                FeatureCard(route: .musicSpace, subtitle: AppRoute.musicSpace.subtitle, tone: .sky)
                FeatureCard(route: .radarPlaylist, subtitle: AppRoute.radarPlaylist.subtitle, tone: .violet)
            }
        } else {
            ViewThatFits(in: .horizontal) {
                GeometryReader { proxy in
                    let cardWidth = proxy.size.width - 28
                    HStack(spacing: 14) {
                        heroColumn(minimumHeight: 142)
                            .frame(width: cardWidth * 0.44)
                        spaciousCard(.musicSpace, tone: .sky)
                            .frame(width: cardWidth * 0.28)
                        spaciousCard(.radarPlaylist, tone: .violet)
                            .frame(width: cardWidth * 0.28)
                    }
                }
                .frame(minWidth: 680)
                .frame(height: 142)

                VStack(spacing: 9) {
                    heroColumn()
                    HStack(spacing: 9) {
                        FeatureCard(route: .musicSpace, subtitle: AppRoute.musicSpace.subtitle, tone: .sky)
                        FeatureCard(route: .radarPlaylist, subtitle: AppRoute.radarPlaylist.subtitle, tone: .violet)
                    }
                }
            }
        }
    }

    private func heroColumn(minimumHeight: CGFloat = 112) -> some View {
        VStack(spacing: 9) {
            DailyRecommendationCard(minimumHeight: minimumHeight)
            // 第一版暂不开放随听空间入口。
            // RoamEntryCard(minimumHeight: minimumHeight)
        }
    }

    private func spaciousCard(_ route: AppRoute, tone: FeatureTone) -> some View {
        NavigationLink(value: route) {
            VStack(alignment: .leading, spacing: 6) {
                FeatureIcon(symbol: route.symbol, tone: tone, size: 40)
                Spacer(minLength: 0)
                Text(route.title)
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(PisaTheme.text)
                Text(route.subtitle)
                    .font(.caption)
                    .foregroundStyle(PisaTheme.secondary)
            }
            .padding(12)
            .frame(maxWidth: .infinity, minHeight: 142, alignment: .leading)
            .background(tone.surface, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
        }
        .buttonStyle(.plain)
    }
}

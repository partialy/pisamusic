import SwiftUI

struct DashboardScroll<Content: View>: View {
    @Environment(\.horizontalSizeClass) private var sizeClass
    var spacing: CGFloat = 20
    var horizontalPadding: CGFloat? = nil
    var lazy = false
    @ViewBuilder var content: () -> Content

    @Environment(\.dockScrollMargin) private var dockScrollMargin

    var body: some View {
        ScrollView {
            Group {
                if lazy { LazyVStack(alignment: .leading, spacing: spacing) { content() } }
                else { VStack(alignment: .leading, spacing: spacing) { content() } }
            }
            .frame(maxWidth: 1120, alignment: .leading)
            .padding(.horizontal, horizontalPadding ?? (sizeClass == .regular ? 28 : 16))
            .padding(.vertical, 12)
            .frame(maxWidth: .infinity)
        }
        .contentMargins(.bottom, dockScrollMargin, for: .scrollContent)
        .scrollEdgeEffectStyle(.soft, for: .bottom)
        .background { AmbientBackdrop() }
        .foregroundStyle(PisaTheme.text)
    }
}

struct FeatureIcon: View {
    let symbol: String
    let tone: FeatureTone
    var size: CGFloat = 34

    var body: some View {
        PisaIcon(symbol, size: size * 0.65, weight: .semibold)
            .foregroundStyle(.white)
            .frame(width: size, height: size)
            .background(tone.iconGradient, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .accessibilityHidden(true)
    }
}

struct FeatureCard: View {
    let route: AppRoute
    let subtitle: String
    let tone: FeatureTone
    var prominent = false

    var body: some View {
        AppRouteLink(route: route) {
            HStack(spacing: 10) {
                FeatureIcon(symbol: route.symbol, tone: tone, size: prominent ? 42 : 34)
                VStack(alignment: .leading, spacing: 4) {
                    Text(route.title)
                        .font((prominent ? Font.body : .subheadline).weight(.semibold))
                        .foregroundStyle(PisaTheme.text)
                    Text(subtitle)
                        .font(.caption)
                        .foregroundStyle(PisaTheme.secondary)
                }
                .fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 0)
                if prominent {
                    PisaIcon("chevron.right", size: 17)
                        .foregroundStyle(tone.accent)
                        .accessibilityHidden(true)
                }
            }
            .padding(12)
            .frame(maxWidth: .infinity, minHeight: prominent ? 84 : 66, alignment: .leading)
            .background(tone.surface, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
            .overlay {
                RoundedRectangle(cornerRadius: 22, style: .continuous)
                    .strokeBorder(tone.accent.opacity(0.12), lineWidth: 1)
            }
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
    }
}

struct FeatureGrid: View {
    let routes: [AppRoute]
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private var columns: [GridItem] {
        [GridItem(dynamicTypeSize.isAccessibilitySize ? .flexible() : .adaptive(minimum: 162), spacing: 9)]
    }

    var body: some View {
        LazyVGrid(columns: columns, alignment: .leading, spacing: 9) {
            ForEach(routes, id: \.self) { route in
                FeatureCard(route: route, subtitle: route.subtitle, tone: route.tone)
            }
        }
    }
}

struct DashboardSectionHeader: View {
    let title: String
    var tone: FeatureTone = .sky
    var destination: AppRoute? = nil
    var actionTitle = "查看更多"

    var body: some View {
        HStack(spacing: 7) {
            Capsule()
                .fill(tone.accent)
                .frame(width: 3, height: 14)
                .accessibilityHidden(true)
            Text(title)
                .font(.headline.weight(.bold))
                .accessibilityAddTraits(.isHeader)
            Spacer()
            if let destination {
                AppRouteLink(route: destination) {
                    HStack(spacing: 3) {
                        Text(actionTitle)
                        PisaIcon("chevron.right", size: 22)
                    }
                    .font(.caption.weight(.medium))
                    .foregroundStyle(PisaTheme.secondary)
                }
                .buttonStyle(.plain)
            }
        }
    }
}

struct DashboardEmptyState: View {
    let symbol: String
    let message: String
    var artwork: String? = nil

    var body: some View {
        HStack(spacing: 12) {
            Group {
                if let artwork {
                    Image(artwork)
                        .resizable()
                        .scaledToFill()
                        .frame(width: 40, height: 40)
                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                } else {
                    PisaIcon(symbol, size: 24)
                        .foregroundStyle(PisaTheme.brand)
                        .frame(width: 40, height: 40)
                        .background(PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                }
            }
            .accessibilityHidden(true)
            Text(message)
                .font(.subheadline)
                .foregroundStyle(PisaTheme.secondary)
            Spacer()
        }
        .padding(.vertical, 8)
    }
}

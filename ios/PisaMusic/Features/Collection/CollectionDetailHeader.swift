import SwiftUI

struct CollectionDetailHeader: View {
    let summary: MusicCollectionSummary
    let artworkHeight: CGFloat
    let scrollOffset: CGFloat
    let isCollectible: Bool
    let isCollected: Bool
    let canPlay: Bool
    let onPlay: () -> Void
    let onCollect: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            hero

            VStack(alignment: .leading, spacing: 14) {
                Text(summary.subtitle)
                    .font(.subheadline)
                    .foregroundStyle(PisaTheme.secondary)
                    .fixedSize(horizontal: false, vertical: true)

                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 10) { actions }
                    VStack(spacing: 10) { actions }
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 12)
            .padding(.bottom, 10)
        }
    }

    private var hero: some View {
        GeometryReader { proxy in
            Image(summary.artwork)
                .resizable()
                .scaledToFill()
                .frame(width: proxy.size.width, height: proxy.size.height + 64)
                .offset(y: -32 + (reduceMotion ? 0 : min(32, max(0, scrollOffset * 0.12))))
                .clipped()
        }
        .frame(height: artworkHeight)
        .overlay {
            LinearGradient(
                stops: [.init(color: .black.opacity(0.27), location: 0),
                        .init(color: .clear, location: 0.40),
                        .init(color: .black.opacity(0.76), location: 1)],
                startPoint: .top, endPoint: .bottom
            )
        }
        .overlay(alignment: .bottomLeading) {
            Text(summary.title)
                .font(.title2.bold())
                .foregroundStyle(.white)
                .lineLimit(2)
                .padding(18)
                .accessibilityAddTraits(.isHeader)
        }
        .clipped()
    }

    @ViewBuilder
    private var actions: some View {
        Button(action: onPlay) {
            Label { Text("播放全部") } icon: { PisaIcon("play.fill", size: 23) }
                .font(.subheadline.bold())
                .fixedSize(horizontal: true, vertical: false)
                .frame(maxWidth: .infinity, minHeight: 52)
                .foregroundStyle(.white)
                .background(FeatureTone.sky.iconGradient, in: RoundedRectangle(cornerRadius: 16))
                .opacity(canPlay ? 1 : 0.45)
        }
        .buttonStyle(PressScaleButtonStyle(pressedScale: 0.96))
        .disabled(!canPlay)

        if isCollectible {
            Button(action: onCollect) {
                Label { Text(isCollected ? "已收藏" : "收藏歌单") } icon: {
                    PisaIcon(isCollected ? "heart.fill" : "heart", size: 23)
                        .contentTransition(.opacity)
                }
                .font(.subheadline.bold())
                .fixedSize(horizontal: true, vertical: false)
                .frame(maxWidth: .infinity, minHeight: 52)
                .foregroundStyle(isCollected ? FeatureTone.rose.accent : PisaTheme.brand)
                .background(PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 16))
            }
            .buttonStyle(PressScaleButtonStyle(pressedScale: 0.96))
            .sensoryFeedback(.selection, trigger: isCollected)
        }
    }
}

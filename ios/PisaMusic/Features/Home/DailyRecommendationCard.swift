import Foundation
import SwiftUI

struct DailyRecommendationCard: View {
    var minimumHeight: CGFloat = 112
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.scenePhase) private var scenePhase
    @Environment(PlayerPresentationCoordinator.self) private var playerPresentation
    @Environment(AppRouter.self) private var router: AppRouter?
    @State private var date = Date()
    @State private var isVisible = false
    @State private var isInViewport = true

    private var day: Int { Calendar.current.component(.day, from: date) }
    private var theme: DailyRecommendationTheme {
        DailyRecommendationTheme.week[Calendar.current.component(.weekday, from: date) - 1]
    }

    var body: some View {
        AppRouteLink(route: AppRoute.dailyRecommendation) {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 9) {
                    VStack(spacing: 1) {
                        Text(theme.weekday)
                            .font(.caption2.weight(.bold))
                            .foregroundStyle(theme.accent)
                        Text(String(format: "%02d", day))
                            .font(.title3.weight(.bold).monospacedDigit())
                            .foregroundStyle(theme.foreground)
                    }
                    .frame(width: 45, height: 45)
                    .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .accessibilityElement(children: .combine)

                    VStack(alignment: .leading, spacing: 3) {
                        Text("每日推荐")
                            .font(.headline.weight(.bold))
                            .foregroundStyle(theme.foreground)
                        Text(colorScheme == .dark ? theme.darkSubtitle : theme.subtitle)
                            .font(.caption)
                            .foregroundStyle(theme.foreground.opacity(0.82))
                    }
                    .fixedSize(horizontal: false, vertical: true)
                    .layoutPriority(1)
                    Spacer(minLength: dynamicTypeSize.isAccessibilitySize ? 0 : 56)
                }

                HStack(spacing: 5) {
                    PisaIcon("play.circle", size: 17)
                    Text(theme.action)
                        .font(.caption.weight(.semibold))
                }
                .foregroundStyle(colorScheme == .dark ? Color(red: 0.08, green: 0.10, blue: 0.14) : Color.white)
                .padding(.horizontal, 12)
                .padding(.vertical, 6)
                .background(theme.accent, in: Capsule())
            }
            .padding(.horizontal, 15)
            .padding(.vertical, 12)
            .frame(maxWidth: .infinity, minHeight: minimumHeight, alignment: .leading)
            .background {
                DailyLottieArtwork(
                    asset: theme.asset,
                    resourceName: theme.asset + (colorScheme == .dark ? "Dark" : "Light"),
                    isPlaying: isVisible && isInViewport && scenePhase == .active && !playerPresentation.isActive && router?.detailDrawerRoute == nil && router?.settingsPresented != true && router?.contactAuthorPresented != true
                )
                .opacity(dynamicTypeSize.isAccessibilitySize ? 0.45 : 1)
            }
            .background(FeatureTone.sky.surface)
            .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .onAppear {
            date = Date()
            isVisible = true
        }
        .onDisappear { isVisible = false }
        .onScrollVisibilityChange(threshold: 0.05) { visible in
            isInViewport = visible
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { date = Date() }
        }
        .onReceive(NotificationCenter.default.publisher(for: .NSCalendarDayChanged)) { _ in
            date = Date()
        }
    }
}

private struct DailyRecommendationTheme {
    let weekday: String
    let asset: String
    let subtitle: String
    let darkSubtitle: String
    let action: String
    let lightAccent: UInt32
    let darkAccent: UInt32
    let lightForeground: UInt32
    let darkForeground: UInt32

    var accent: Color { PisaTheme.adaptive(lightAccent, darkAccent) }
    var foreground: Color { PisaTheme.adaptive(lightForeground, darkForeground) }

    // 与 Android 每周 Lottie 主题及日夜文案对应。
    static let week: [Self] = [
        .init(weekday: "周日", asset: "DailyAmber", subtitle: "把时光调成喜欢", darkSubtitle: "慢下来，听自己", action: "静享时光", lightAccent: 0x9A6A12, darkAccent: 0xF8D37C, lightForeground: 0x664B16, darkForeground: 0xFFF1CC),
        .init(weekday: "周一", asset: "DailyAzure", subtitle: "好心情，从音乐开始", darkSubtitle: "让旋律抚平疲惫", action: "开启心情", lightAccent: 0x1565C0, darkAccent: 0x64C8FF, lightForeground: 0x16436C, darkForeground: 0xEAF6FF),
        .init(weekday: "周二", asset: "DailyMint", subtitle: "遇见今日好声音", darkSubtitle: "在旋律里放空", action: "邂逅旋律", lightAccent: 0x0F7661, darkAccent: 0x72E3C0, lightForeground: 0x184C40, darkForeground: 0xE6FFF3),
        .init(weekday: "周三", asset: "DailyViolet", subtitle: "给生活加点旋律", darkSubtitle: "把心事交给音乐", action: "解锁灵感", lightAccent: 0x6C47BC, darkAccent: 0xCDB6FF, lightForeground: 0x4A356F, darkForeground: 0xF5EDFF),
        .init(weekday: "周四", asset: "DailyPeach", subtitle: "好音乐，不期而遇", darkSubtitle: "静享此刻的旋律", action: "即刻聆听", lightAccent: 0xB9572A, darkAccent: 0xFFC194, lightForeground: 0x743B24, darkForeground: 0xFFF0E3),
        .init(weekday: "周五", asset: "DailyRose", subtitle: "快乐即刻开场", darkSubtitle: "今夜，尽情沉浸", action: "点燃节拍", lightAccent: 0xB74677, darkAccent: 0xFFAED0, lightForeground: 0x743450, darkForeground: 0xFFEBF5),
        .init(weekday: "周六", asset: "DailyIndigo", subtitle: "随心听，自在生活", darkSubtitle: "与音乐共度良宵", action: "随心畅听", lightAccent: 0x4B56BA, darkAccent: 0xA8BAFF, lightForeground: 0x343E80, darkForeground: 0xEDF0FF),
    ]
}

import SwiftUI

/// 顶栏连续透明度由滚动位置决定，避免跨过阈值时突然出现背景。
struct PisaDetailChrome: Equatable {
    let backgroundOpacity: Double
    let titleOpacity: Double
    let showsArtwork: Bool

    static let solid = Self(backgroundOpacity: 1, titleOpacity: 1, showsArtwork: false)

    static func scrolling(offset: CGFloat) -> Self {
        Self(backgroundOpacity: eased(progress(offset / 88)), titleOpacity: 1, showsArtwork: false)
    }

    static func artwork(offset: CGFloat, height: CGFloat, immersive: Bool, searching: Bool) -> Self {
        guard !searching else { return .solid }
        let start = max(0, height - 132)
        let end = max(start + 1, height - 12)
        let collapse = progress((offset - start) / (end - start))
        return Self(
            backgroundOpacity: immersive ? eased(collapse) : 1,
            titleOpacity: eased(progress((collapse - 0.25) / 0.75)),
            showsArtwork: immersive
        )
    }

    private static func progress(_ value: CGFloat) -> Double {
        Double(min(1, max(0, value)))
    }

    private static func eased(_ progress: Double) -> Double {
        progress * progress * (3 - 2 * progress)
    }
}

private struct PisaDetailNavigationModifier<Actions: ToolbarContent>: ViewModifier {
    let title: String
    let chrome: PisaDetailChrome
    let titleWidth: CGFloat
    let titleAccessibilityLabel: String
    let backIdentifier: String
    let onClose: (() -> Void)?
    let onTitleTap: (() -> Void)?
    let headerOwnsBackdrop: Bool
    @ToolbarContentBuilder var actions: () -> Actions

    @Environment(\.colorScheme) private var colorScheme

    func body(content: Content) -> some View {
        let darkArtwork = chrome.showsArtwork && chrome.backgroundOpacity < 0.55
        // 顶栏图标临时使用深色方案时，背景仍按页面本身的主题连续渐显。
        let canvas = PisaTheme.canvas(for: colorScheme)
        let foreground = darkArtwork || colorScheme == .dark
            ? Color.white.opacity(0.96) : Color.black.opacity(0.92)

        content
            .overlay(alignment: .top) {
                if !headerOwnsBackdrop {
                    DetailToolbarBackdrop(color: canvas, opacity: chrome.backgroundOpacity)
                        .allowsHitTesting(false)
                        .accessibilityHidden(true)
                }
            }
            .scrollEdgeEffectHidden(true, for: .top)
            .toolbar { toolbar(foreground: foreground) }
            .toolbarBackgroundVisibility(.hidden, for: .navigationBar)
            .toolbarColorScheme(darkArtwork ? .dark : colorScheme, for: .navigationBar)
            .tint(foreground)
            .navigationTitle("")
            .navigationBarTitleDisplayMode(.inline)
    }

    @ToolbarContentBuilder
    private func toolbar(foreground: Color) -> some ToolbarContent {
        if let onClose {
            ToolbarItem(placement: .topBarLeading) {
                Button(action: onClose) {
                    PisaIcon("chevron.left", size: 22)
                }
                .accessibilityLabel("返回")
                .accessibilityIdentifier(backIdentifier)
            }
        }

        if !title.isEmpty {
            ToolbarItem(placement: .topBarLeading) {
                if let onTitleTap {
                    Button(action: onTitleTap) {
                        titleLabel(foreground: foreground)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(titleAccessibilityLabel)
                    .accessibilityValue(title)
                    .accessibilityHidden(chrome.titleOpacity < 0.5)
                    .allowsHitTesting(chrome.titleOpacity >= 0.5)
                } else {
                    titleLabel(foreground: foreground)
                        .accessibilityAddTraits(.isHeader)
                }
            }
            .sharedBackgroundVisibility(.hidden)
        }

        actions()
    }

    private func titleLabel(foreground: Color) -> some View {
        Text(title)
            .font(.headline)
            .foregroundStyle(foreground)
            .lineLimit(1)
            .frame(maxWidth: titleWidth, alignment: .leading)
            .fixedSize(horizontal: true, vertical: false)
            .opacity(chrome.titleOpacity)
    }
}

/// 内容的顶部安全区之外单独绘制导航底色，透明度变化不重建系统工具栏材质。
private struct DetailToolbarBackdrop: View {
    let color: Color
    let opacity: Double

    var body: some View {
        GeometryReader { viewport in
            GeometryReader { full in
                color.opacity(opacity)
                    .frame(height: max(0, full.size.height - viewport.size.height))
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            }
            .ignoresSafeArea(.container, edges: .top)
        }
    }
}

extension View {
    /// 固定页头从导航安全区连续渐变到列表底色，滚动时统一淡出。
    func pisaAmbientDetailHeader(chrome: PisaDetailChrome) -> some View {
        background {
            ZStack {
                PisaTheme.canvas
                LinearGradient(
                    colors: [PisaTheme.ambientTop, PisaTheme.ambientMiddle, PisaTheme.canvas],
                    startPoint: .top,
                    endPoint: .bottom
                )
                .opacity(1 - chrome.backgroundOpacity)
            }
            .ignoresSafeArea(.container, edges: .top)
            .accessibilityHidden(true)
        }
    }

    func pisaDetailNavigation<Actions: ToolbarContent>(
        title: String,
        chrome: PisaDetailChrome = .solid,
        titleWidth: CGFloat = 180,
        titleAccessibilityLabel: String = "回到顶部",
        backIdentifier: String = "detail.drawer.back",
        onClose: (() -> Void)? = nil,
        onTitleTap: (() -> Void)? = nil,
        headerOwnsBackdrop: Bool = false,
        @ToolbarContentBuilder actions: @escaping () -> Actions
    ) -> some View {
        modifier(PisaDetailNavigationModifier(
            title: title, chrome: chrome, titleWidth: titleWidth,
            titleAccessibilityLabel: titleAccessibilityLabel, backIdentifier: backIdentifier,
            onClose: onClose, onTitleTap: onTitleTap,
            headerOwnsBackdrop: headerOwnsBackdrop, actions: actions
        ))
    }

    func pisaDetailNavigation(
        title: String,
        chrome: PisaDetailChrome = .solid,
        onClose: (() -> Void)? = nil,
        onTitleTap: (() -> Void)? = nil,
        headerOwnsBackdrop: Bool = false
    ) -> some View {
        pisaDetailNavigation(title: title, chrome: chrome, onClose: onClose, onTitleTap: onTitleTap,
                             headerOwnsBackdrop: headerOwnsBackdrop) {
            ToolbarItemGroup(placement: .topBarTrailing) { EmptyView() }
        }
    }
}

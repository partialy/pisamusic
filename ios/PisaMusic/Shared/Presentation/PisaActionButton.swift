import SwiftUI

/// 通用全宽操作按钮。尺寸、背景及命中区域均属于按钮标签。
struct PisaActionButton: View {
    enum Style {
        case primary, secondary, destructive

        var foreground: Color {
            switch self {
            case .primary: PisaTheme.adaptive(0xFFFFFF, 0x111318)
            case .secondary: PisaTheme.brand
            case .destructive: FeatureTone.rose.accent
            }
        }

        var background: Color {
            switch self {
            case .primary: PisaTheme.adaptive(0x005BC7, 0x38BDF8)
            case .secondary: PisaTheme.brand.opacity(0.10)
            case .destructive: FeatureTone.rose.accent.opacity(0.08)
            }
        }
    }

    let title: String
    var symbol: String?
    var style: Style = .primary
    var height: CGFloat = 48
    let action: () -> Void

    @Environment(\.isEnabled) private var isEnabled
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        Button(role: style == .destructive ? .destructive : nil, action: action) {
            HStack(spacing: 8) {
                if let symbol { PisaIcon(symbol, size: 23) }
                Text(title).font(.subheadline.weight(.semibold))
            }
            .foregroundStyle(isEnabled ? style.foreground : PisaTheme.tertiary)
            .fixedSize(horizontal: false, vertical: true)
            .padding(.horizontal, 10)
            .frame(maxWidth: .infinity, minHeight: height)
            .background(isEnabled ? style.background : PisaTheme.mutedSurface, in: Capsule())
            .contentShape(Rectangle())
        }
        .buttonStyle(ActionPressStyle(reduceMotion: reduceMotion))
    }
}

private struct ActionPressStyle: ButtonStyle {
    let reduceMotion: Bool

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .opacity(configuration.isPressed ? 0.78 : 1)
            .scaleEffect(configuration.isPressed && !reduceMotion ? 0.985 : 1)
            .animation(reduceMotion ? nil : .easeOut(duration: 0.16), value: configuration.isPressed)
    }
}

import SwiftUI
import UIKit

enum PisaTheme {
    private static let lightCanvas: UInt32 = 0xFBFBFD
    private static let darkCanvas: UInt32 = 0x111318
    static let canvas = adaptive(lightCanvas, darkCanvas)

    static func canvas(for scheme: ColorScheme) -> Color {
        let value = scheme == .dark ? darkCanvas : lightCanvas
        return Color(
            red: Double((value >> 16) & 255) / 255,
            green: Double((value >> 8) & 255) / 255,
            blue: Double(value & 255) / 255
        )
    }
    static let mutedSurface = adaptive(0xF2F4F8, 0x1E222B)
    static let text = adaptive(0x14171F, 0xF4F6FB)
    static let secondary = adaptive(0x646C7A, 0x9AA3B2)
    static let tertiary = adaptive(0x959DAA, 0x6A7282)
    static let brand = adaptive(0x0077FF, 0x38BDF8)
    static let ambientTop = adaptive(0xE8F3FF, 0x162238)
    static let ambientMiddle = adaptive(0xF3F8FF, 0x131926)

    static func adaptive(_ light: UInt32, _ dark: UInt32) -> Color {
        Color(uiColor: UIColor { traits in
            let value = traits.userInterfaceStyle == .dark ? dark : light
            return UIColor(
                red: CGFloat((value >> 16) & 255) / 255,
                green: CGFloat((value >> 8) & 255) / 255,
                blue: CGFloat(value & 255) / 255,
                alpha: 1
            )
        })
    }
}

enum FeatureTone {
    case rose, sky, violet, emerald, amber

    var accent: Color {
        switch self {
        case .rose: PisaTheme.adaptive(0xE11D48, 0xFDA4AF)
        case .sky: PisaTheme.adaptive(0x0369A1, 0xBAE6FD)
        case .violet: PisaTheme.adaptive(0x6D28D9, 0xDDD6FE)
        case .emerald: PisaTheme.adaptive(0x047857, 0xA7F3D0)
        case .amber: PisaTheme.adaptive(0xB45309, 0xFDE68A)
        }
    }

    var surface: LinearGradient {
        let colors: [Color]
        switch self {
        case .rose: colors = [PisaTheme.adaptive(0xFFF5F7, 0x38212D), PisaTheme.adaptive(0xFFDCE6, 0x291C25)]
        case .sky: colors = [PisaTheme.adaptive(0xF2F9FF, 0x1B344A), PisaTheme.adaptive(0xCFE8FF, 0x1A2939)]
        case .violet: colors = [PisaTheme.adaptive(0xF7F4FF, 0x302642), PisaTheme.adaptive(0xE2D8FF, 0x251E35)]
        case .emerald: colors = [PisaTheme.adaptive(0xF0FDF7, 0x1C3630), PisaTheme.adaptive(0xC7F6DC, 0x192925)]
        case .amber: colors = [PisaTheme.adaptive(0xFFFBF0, 0x3B3021), PisaTheme.adaptive(0xFFE8BA, 0x2D261C)]
        }
        return LinearGradient(colors: colors, startPoint: .topLeading, endPoint: .bottomTrailing)
    }

    var iconGradient: LinearGradient {
        let colors: [Color]
        switch self {
        case .rose: colors = [PisaTheme.adaptive(0xFF6584, 0xFF6584), PisaTheme.adaptive(0xF43F5E, 0xF43F5E)]
        case .sky: colors = [PisaTheme.adaptive(0x38BDF8, 0x38BDF8), PisaTheme.adaptive(0x0284C7, 0x0284C7)]
        case .violet: colors = [PisaTheme.adaptive(0xA78BFA, 0xA78BFA), PisaTheme.adaptive(0x7C3AED, 0x7C3AED)]
        case .emerald: colors = [PisaTheme.adaptive(0x34D399, 0x34D399), PisaTheme.adaptive(0x059669, 0x059669)]
        case .amber: colors = [PisaTheme.adaptive(0xFBBF24, 0xFBBF24), PisaTheme.adaptive(0xF59E0B, 0xF59E0B)]
        }
        return LinearGradient(colors: colors, startPoint: .topLeading, endPoint: .bottomTrailing)
    }
}

struct AmbientBackdrop: View {
    var body: some View {
        ZStack(alignment: .top) {
            PisaTheme.canvas
            ZStack {
                LinearGradient(
                    colors: [PisaTheme.ambientTop, PisaTheme.ambientMiddle, PisaTheme.canvas],
                    startPoint: .top,
                    endPoint: .bottom
                )
                RadialGradient(
                    colors: [.cyan.opacity(0.13), .clear],
                    center: .topLeading,
                    startRadius: 0,
                    endRadius: 220
                )
            }
            .frame(height: 300)
        }
        .ignoresSafeArea()
        .accessibilityHidden(true)
    }
}

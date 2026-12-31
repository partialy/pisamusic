import SwiftUI

struct PisaInputRow<Content: View>: View {
    let symbol: String
    let focused: Bool
    @ViewBuilder var content: () -> Content

    var body: some View {
        HStack(spacing: 12) {
            PisaIcon(symbol, size: 22)
                .foregroundStyle(focused ? PisaTheme.brand : PisaTheme.secondary)
                .accessibilityHidden(true)
            content()
        }
        .font(.body)
        .padding(.horizontal, 14)
        .frame(minHeight: 54)
        .background(PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 14))
        .overlay {
            RoundedRectangle(cornerRadius: 14)
                .strokeBorder(focused ? PisaTheme.brand.opacity(0.8) : PisaTheme.tertiary.opacity(0.18), lineWidth: 1)
                .allowsHitTesting(false)
        }
    }
}

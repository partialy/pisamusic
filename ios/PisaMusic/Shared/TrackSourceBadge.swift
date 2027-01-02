import SwiftUI

struct TrackSourceBadge: View {
    let identity: MusicSourceBadgeIdentity?
    var onPlayer = false
    var isActive = true
    var size: CGFloat = 16

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.horizontalSizeClass) private var sizeClass

    var body: some View {
        if let identity {
            let label = identity.label(compact: sizeClass != .regular)
            let colors = isActive ? TrackSourcePalette.resolve(identity.source, scheme: colorScheme, onPlayer: onPlayer) : .inactive
            let shape = RoundedRectangle(cornerRadius: size > 16 ? size * 0.22 : 2)
            Text(label)
                .font(.system(size: size >= 30 ? 15 : 9, weight: .bold).monospaced())
                .foregroundStyle(colors.text)
                .padding(.horizontal, label.count == 1 ? 0 : 3)
                .frame(minWidth: size, minHeight: size)
                .fixedSize()
                .background(colors.fill, in: shape)
                .overlay { shape.strokeBorder(colors.border, lineWidth: 0.5) }
                .accessibilityLabel(label)
        }
    }
}

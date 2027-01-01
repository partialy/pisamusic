import SwiftUI

struct TrackSourceBadge: View {
    let text: String
    var source: MusicSource? = nil
    var usesFullLabel = false
    var onPlayer = false
    var isActive = true

    @Environment(\.colorScheme) private var colorScheme

    private var label: String {
        usesFullLabel ? (source?.fullLabel ?? text) : (source?.shortLabel ?? MusicSource.shortLabel(for: text))
    }

    private var palette: TrackSourcePalette {
        guard isActive, let resolved = source ?? MusicSource.badgeSource(for: text) else {
            return .fallback(inactive: !isActive)
        }
        return .resolve(resolved, scheme: colorScheme, onPlayer: onPlayer)
    }

    var body: some View {
        let colors = palette
        let shape = RoundedRectangle(cornerRadius: 2)
        Text(label)
            .font(.system(size: 10, weight: .bold).monospaced())
            .foregroundStyle(colors.text)
            .padding(.horizontal, label.count == 1 ? 0 : 4)
            .frame(minWidth: 16, minHeight: 16)
            .background(colors.fill, in: shape)
            .overlay { shape.strokeBorder(colors.border, lineWidth: 0.5) }
            .accessibilityLabel((source ?? MusicSource.badgeSource(for: text))?.fullLabel ?? text)
    }
}

import SwiftUI

struct TrackSourceBadge: View {
    let text: String
    var source: MusicSource? = nil
    var usesFullLabel = false

    private var tone: Color {
        if source == .kgLite { return .purple }
        if source == .local || text == "L" { return .green }
        return PisaTheme.brand
    }

    var body: some View {
        Text(usesFullLabel ? (source?.fullLabel ?? text) : (source?.shortLabel ?? MusicSource.shortLabel(for: text)))
            .font(.system(size: 10, weight: .bold).monospaced())
            .foregroundStyle(tone)
            .padding(.horizontal, 4)
            .padding(.vertical, 2)
            .background(tone.opacity(0.10), in: RoundedRectangle(cornerRadius: 3))
            .accessibilityLabel(source?.fullLabel ?? text)
    }
}

import SwiftUI

struct ProfileStatistic: View {
    let title: String
    let value: Int
    let symbol: String
    let tone: FeatureTone

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 7) {
                PisaIcon(symbol, size: 20)
                    .foregroundStyle(tone.accent)
                    .frame(width: 32, height: 32)
                    .background(tone.accent.opacity(0.12), in: RoundedRectangle(cornerRadius: 10))
                Text(value.formatted())
                    .font(.title3.bold().monospacedDigit())
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
            }
            Text(title)
                .font(.caption.weight(.medium))
                .foregroundStyle(PisaTheme.secondary)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(tone.surface, in: RoundedRectangle(cornerRadius: 16))
        .accessibilityElement(children: .combine)
    }
}

struct ProfileSection<Content: View>: View {
    let title: String
    let tone: FeatureTone
    @ViewBuilder var content: () -> Content

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                Capsule().fill(tone.accent).frame(width: 4, height: 16)
                Text(title)
                    .font(.headline)
                    .accessibilityAddTraits(.isHeader)
            }
            VStack(spacing: 0, content: content)
                .background(PisaTheme.canvas, in: RoundedRectangle(cornerRadius: 16))
                .overlay {
                    RoundedRectangle(cornerRadius: 16)
                        .strokeBorder(PisaTheme.tertiary.opacity(0.14), lineWidth: 1)
                        .allowsHitTesting(false)
                }
        }
    }
}

struct ProfileRowLabel: View {
    let title: String
    let value: String
    var symbol: String?

    var body: some View {
        HStack(spacing: 10) {
            Text(title)
                .font(.subheadline.weight(.medium))
                .foregroundStyle(PisaTheme.text)
                .fixedSize(horizontal: true, vertical: false)
            Spacer(minLength: 4)
            Text(value)
                .font(.subheadline)
                .foregroundStyle(PisaTheme.secondary)
                .lineLimit(1)
                .truncationMode(.middle)
            if let symbol {
                PisaIcon(symbol, size: 17)
                    .foregroundStyle(PisaTheme.tertiary)
            }
        }
        .padding(.horizontal, 14)
        .frame(minHeight: 49)
        .contentShape(Rectangle())
    }
}

struct ProfileRow: View {
    let title: String
    let value: String
    var symbol = "chevron.right"
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            ProfileRowLabel(title: title, value: value, symbol: symbol)
        }
        .buttonStyle(.plain)
    }
}

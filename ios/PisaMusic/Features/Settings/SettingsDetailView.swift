import SwiftUI

struct SettingsDetailView: View {
    let category: SettingsCategory
    let library: LibraryCatalog
    let showHeading: Bool

    @Environment(\.dockScrollMargin) private var dockScrollMargin

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if showHeading {
                HStack(spacing: 12) {
                    PisaIcon(category.symbol, size: 27)
                        .foregroundStyle(category.tint)
                        .frame(width: 46, height: 46)
                        .background(category.tint.opacity(0.12), in: RoundedRectangle(cornerRadius: 13))
                    Text(category.title)
                        .font(.title2.bold())
                        .accessibilityIdentifier("settings.detail.title")
                }
                .padding(.horizontal, 24)
                .padding(.vertical, 14)
            }

            Form {
                switch category {
                case .playback, .audio, .lyrics, .download:
                    SettingsMusicSections(category: category)
                case .account, .appearance, .player:
                    SettingsPersonalSections(category: category, profile: library.profile)
                default:
                    SettingsUtilitySections(category: category, library: library)
                }
            }
            .formStyle(.grouped)
            .scrollContentBackground(.hidden)
            .contentMargins(.bottom, dockScrollMargin, for: .scrollContent)
            .scrollEdgeEffectStyle(.soft, for: .bottom)
            .tint(PisaTheme.brand)
        }
    }
}

struct SettingsUnavailableRow: View {
    let title: String

    var body: some View {
        LabeledContent(title, value: "待接入")
    }
}

struct SettingsSliderRow: View {
    let title: String
    let valueText: String
    @Binding var value: Double
    let range: ClosedRange<Double>
    var step: Double = 0.05

    var body: some View {
        VStack(spacing: 10) {
            HStack {
                Text(title)
                Spacer()
                Text(valueText)
                    .font(.subheadline.monospacedDigit())
                    .foregroundStyle(PisaTheme.secondary)
            }
            Slider(value: $value, in: range, step: step)
                .accessibilityLabel(title)
        }
        .padding(.vertical, 4)
    }
}

import SwiftUI

struct SettingsDetailView: View {
    let category: SettingsCategory
    let subpage: SettingsSubpage?
    let library: LibraryCatalog

    @Environment(\.dockScrollMargin) private var dockScrollMargin

    var body: some View {
        if category == .developer && subpage == nil {
            DeveloperComponentsView()
        } else {
            settingsForm
        }
    }

    private var settingsForm: some View {
        Form {
            if let subpage {
                SettingsNestedSections(page: subpage)
            } else {
                Section {
                    overview
                }
                switch category {
                case .playback, .audio, .lyrics, .download:
                    SettingsMusicSections(category: category)
                case .account, .appearance, .player:
                    SettingsPersonalSections(category: category)
                default:
                    SettingsUtilitySections(category: category, library: library)
                }
            }
        }
        .formStyle(.grouped)
        .scrollContentBackground(.hidden)
        .contentMargins(.bottom, dockScrollMargin, for: .scrollContent)
        .scrollEdgeEffectStyle(.soft, for: .bottom)
        .tint(PisaTheme.brand)
    }

    private var overview: some View {
        HStack(alignment: .top, spacing: 15) {
            PisaIcon(category.symbol, size: 31)
                .foregroundStyle(category.tint)
                .frame(width: 54, height: 54)
                .background(category.tint.opacity(0.14), in: RoundedRectangle(cornerRadius: 16))
            VStack(alignment: .leading, spacing: 6) {
                Text(category.title)
                    .font(.title2.weight(.bold))
                Text(category.overview)
                    .font(.subheadline)
                    .foregroundStyle(PisaTheme.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Spacer(minLength: 0)
        }
        .padding(.vertical, 10)
    }
}

/// 二级设置统一从右侧栈打开，原分类页保留选择状态。
struct SettingsNavigationRow: View {
    let title: String
    let value: String
    let destination: SettingsSubpage

    @Environment(\.openSettingsDetail) private var openDetail

    var body: some View {
        Button { openDetail(destination) } label: {
            HStack(spacing: 8) {
                Text(title)
                    .foregroundStyle(PisaTheme.text)
                Spacer(minLength: 4)
                if !value.isEmpty {
                    Text(value)
                        .foregroundStyle(PisaTheme.secondary)
                        .lineLimit(1)
                }
                PisaIcon("chevron.right", size: 15)
                    .foregroundStyle(PisaTheme.tertiary)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(title)
        .accessibilityValue(value)
        .accessibilityIdentifier("settings.detail.link.\(destination.title)")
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
    var onEditingChanged: (Bool) -> Void = { _ in }
    @State private var isEditing = false

    var body: some View {
        VStack(spacing: 10) {
            HStack {
                Text(title)
                Spacer()
                Text(valueText)
                    .font(.subheadline.monospacedDigit())
                    .foregroundStyle(PisaTheme.secondary)
            }
            Slider(value: $value, in: range, step: step) { editing in
                isEditing = editing
                onEditingChanged(editing)
            }
                .accessibilityLabel(title)
        }
        .padding(.vertical, 4)
        .onDisappear {
            if isEditing {
                isEditing = false
                onEditingChanged(false)
            }
        }
    }
}

import SwiftUI

/// 两栏各自的顶部操作区，返回按钮使用现有原生玻璃表面。
struct SettingsPaneHeader: View {
    let title: String
    var titleIdentifier: String = "settings.detail.title"
    var backIdentifier: String = "settings.detail.back"
    var backLabel: String = "返回上一层"
    var onBack: (() -> Void)?

    var body: some View {
        HStack(spacing: 12) {
            if let onBack {
                Button(action: onBack) {
                    PisaIcon("chevron.left", size: 23, weight: .semibold)
                        .foregroundStyle(PisaTheme.text)
                        .frame(width: 44, height: 44)
                        .nativeGlassSurface(
                            in: Circle(),
                            interactive: true,
                            fallbackFill: PisaTheme.canvas.opacity(0.92)
                        )
                }
                .buttonStyle(.plain)
                .accessibilityLabel(backLabel)
                .accessibilityIdentifier(backIdentifier)
            } else {
                Color.clear
                    .frame(width: 44, height: 44)
                    .accessibilityHidden(true)
            }

            Text(title)
                .font(.headline.weight(.semibold))
                .foregroundStyle(PisaTheme.text)
                .lineLimit(1)
                .minimumScaleFactor(0.75)
                .frame(maxWidth: .infinity)
                .accessibilityIdentifier(titleIdentifier)

            Color.clear
                .frame(width: 44, height: 44)
                .accessibilityHidden(true)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 5)
    }
}

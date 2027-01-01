import SwiftUI
import UIKit

/// Android 音/译竖向线框药丸，二选一，单音源提供独立圆形按钮。
struct PlayerSecondaryLyricControls: View {
    let hasTranslation: Bool
    let hasRomanization: Bool
    @Binding var showTranslation: Bool
    @Binding var showRomanization: Bool
    let onInteraction: () -> Void

    private var romanActive: Bool { hasRomanization && (showRomanization || (!hasTranslation && showTranslation)) }
    private var translationActive: Bool {
        hasTranslation && !romanActive && (showTranslation || (!hasRomanization && showRomanization))
    }
    private var active: Bool { romanActive || translationActive }
    private let inactive = Color(white: 191 / 255).opacity(0.6)

    var body: some View {
        Group {
            if hasTranslation && hasRomanization {
                VStack(spacing: 0) {
                    segment("音", selected: romanActive, roman: true)
                    Rectangle().fill(inactive).frame(width: 22, height: 0.85).allowsHitTesting(false)
                    segment("译", selected: translationActive, roman: false)
                }
                .frame(width: 44, height: 44)
                .overlay {
                    Capsule().stroke(active ? .white : inactive, lineWidth: 1.15)
                        .frame(width: 24, height: 42).allowsHitTesting(false)
                }
            } else {
                let roman = hasRomanization
                Button {
                    change(roman: roman, selected: active)
                } label: {
                    Text(roman ? "音" : "译")
                        .font(.system(size: 10.5, weight: active ? .bold : .regular))
                        .foregroundStyle(active ? .white : inactive)
                        .frame(width: 26, height: 26)
                        .background(active ? .white.opacity(0.13) : .clear, in: Circle())
                        .overlay { Circle().stroke(active ? .white : inactive, lineWidth: 1.15) }
                        .frame(width: 44, height: 44).contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(roman ? "音译开关" : "译文开关")
                .accessibilityIdentifier(roman ? "player.lyrics.romanization" : "player.lyrics.translation")
                .accessibilityValue(active ? "已开启" : "已关闭")
            }
        }
        .padding(.trailing, 20)
        .frame(maxWidth: .infinity, alignment: .trailing)
    }

    private func segment(_ text: String, selected: Bool, roman: Bool) -> some View {
        Button {
            change(roman: roman, selected: selected)
        } label: {
            Text(text)
                .font(.system(size: 10.5, weight: selected ? .bold : .regular))
                .foregroundStyle(selected ? .white : inactive)
                .frame(width: 22, height: 20)
                .background(
                    selected ? .white.opacity(0.13) : .clear,
                    in: UnevenRoundedRectangle(
                        topLeadingRadius: roman ? 12 : 0, bottomLeadingRadius: roman ? 0 : 12,
                        bottomTrailingRadius: roman ? 0 : 12, topTrailingRadius: roman ? 12 : 0)
                )
                .frame(width: 44, height: 21).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(roman ? "音译开关" : "译文开关")
        .accessibilityIdentifier(roman ? "player.lyrics.romanization" : "player.lyrics.translation")
        .accessibilityValue(selected ? "已开启" : "已关闭")
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    private func change(roman: Bool, selected: Bool) {
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        showRomanization = roman && !selected
        showTranslation = !roman && !selected
        onInteraction()
    }
}

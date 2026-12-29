import SwiftUI
import UIKit

/// 歌词副行开关单独占用一行，背景只绘制。
struct PlayerSecondaryLyricControls: View {
    let hasTranslation: Bool
    let hasRomanization: Bool
    @Binding var showTranslation: Bool
    @Binding var showRomanization: Bool
    let onInteraction: () -> Void

    var body: some View {
        HStack(spacing: 0) {
            if hasRomanization {
                toggle("音", label: "音译开关", isOn: $showRomanization, id: "player.lyrics.romanization")
            }
            if hasTranslation && hasRomanization {
                Rectangle()
                    .fill(.white.opacity(0.25))
                    .frame(width: 1, height: 14)
                    .allowsHitTesting(false)
            }
            if hasTranslation {
                toggle("译", label: "译文开关", isOn: $showTranslation, id: "player.lyrics.translation")
            }
        }
        .background {
            Capsule()
                .fill(.black.opacity(0.38))
                .frame(height: 36)
                .allowsHitTesting(false)
        }
        .padding(.trailing, 20)
        .frame(maxWidth: .infinity, alignment: .trailing)
    }

    private func toggle(_ title: String, label: String, isOn: Binding<Bool>, id: String) -> some View {
        Button {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            isOn.wrappedValue.toggle()
            onInteraction()
        } label: {
            Text(title)
                .font(.system(size: 12, weight: .bold))
                .foregroundStyle(.white.opacity(isOn.wrappedValue ? 1 : 0.52))
                .frame(width: 36, height: 30)
                .background(isOn.wrappedValue ? .white.opacity(0.22) : .clear, in: Capsule())
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
        .accessibilityValue(isOn.wrappedValue ? "已开启" : "已关闭")
        .accessibilityAddTraits(isOn.wrappedValue ? .isSelected : [])
        .accessibilityIdentifier(id)
    }
}

struct PlayerLyricSeekButton: View {
    let time: TimeInterval
    let action: () -> Void

    var body: some View {
        let seconds = Int(max(0, time))
        let timestamp = String(format: "%02d:%02d", seconds / 60, seconds % 60)
        Button(action: action) {
            HStack(spacing: 8) {
                Text(timestamp)
                    .font(.system(size: 11, weight: .semibold).monospacedDigit())
                Rectangle()
                    .fill(.white.opacity(0.35))
                    .frame(height: 1)
                PisaIcon("play.fill", size: 16, weight: .bold)
            }
            .foregroundStyle(.white.opacity(0.9))
            .padding(.horizontal, 12)
            .frame(height: 44)
            .background {
                Color.clear
                    .frame(height: 32)
                    .nativeGlassSurface(in: Capsule(), tint: .white.opacity(0.12), fallbackFill: .black.opacity(0.36))
                    .allowsHitTesting(false)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .padding(.horizontal, 18)
        .accessibilityLabel("跳到选中的歌词")
        .accessibilityValue(timestamp)
        .accessibilityIdentifier("player.lyrics.seek")
    }
}

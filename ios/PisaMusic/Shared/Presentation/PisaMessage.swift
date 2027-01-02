import SwiftUI

extension EnvironmentValues {
    @Entry var postMessage: (PisaMessage) -> Void = { _ in }
}

/// 持久表单反馈和短暂消息提示共用语义、配色及文字样式。
struct PisaMessage: Identifiable {
    enum Tone {
        case info, success, warning, error

        var color: Color {
            switch self {
            case .info: PisaTheme.brand
            case .success: FeatureTone.emerald.accent
            case .warning: FeatureTone.amber.accent
            case .error: FeatureTone.rose.accent
            }
        }
    }

    let id = UUID()
    let text: String
    var tone: Tone = .info

    init(_ text: String, tone: Tone = .info) {
        self.text = text
        self.tone = tone
    }
}

struct PisaMessageText: View {
    let message: PisaMessage

    var body: some View {
        Text(message.text)
            .font(.footnote.weight(.medium))
            .foregroundStyle(message.tone.color)
            .fixedSize(horizontal: false, vertical: true)
    }
}

private struct PisaToastModifier: ViewModifier {
    @Binding var message: PisaMessage?
    let identifier: String
    let topInset: CGFloat
    let duration: TimeInterval
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func body(content: Content) -> some View {
        content.overlay(alignment: .top) {
            if let current = message {
                PisaMessageText(message: current)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 11)
                    .nativeGlassSurface(in: Capsule(), fallbackFill: PisaTheme.canvas.opacity(0.92))
                    .padding(.horizontal, 18)
                    .padding(.top, topInset)
                    .accessibilityIdentifier(identifier)
                    .allowsHitTesting(false)
                    .transition(reduceMotion ? .opacity : .move(edge: .top).combined(with: .opacity))
                    .task(id: current.id) {
                        do {
                            try await Task.sleep(for: .seconds(duration))
                            if message?.id == current.id { message = nil }
                        } catch {}
                    }
            }
        }
        .animation(reduceMotion ? nil : .easeInOut(duration: 0.2), value: message?.id)
    }
}

extension View {
    func pisaToast(
        _ message: Binding<PisaMessage?>,
        identifier: String = "pisa.toast",
        topInset: CGFloat = 64,
        duration: TimeInterval = 5
    ) -> some View {
        modifier(PisaToastModifier(message: message, identifier: identifier, topInset: topInset, duration: duration))
    }
}

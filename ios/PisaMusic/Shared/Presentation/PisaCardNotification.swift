import SwiftUI

struct PisaCardNotification: Identifiable {
    let id = UUID()
    let title: String
    let message: String
    var tone: PisaMessage.Tone = .info
    var duration: TimeInterval? = 6
    var actionTitle: String? = nil
    var onAction: (() -> Void)? = nil
}

/// 每个窗口维护一组卡片通知，按到达顺序展示，避免新消息覆盖正在阅读的内容。
@MainActor
@Observable
final class PisaCardNotificationCenter {
    private(set) var current: PisaCardNotification?
    private var pending: [PisaCardNotification] = []

    func post(_ notification: PisaCardNotification) {
        if current == nil {
            current = notification
        } else {
            pending.append(notification)
        }
    }

    func dismiss(id: UUID) {
        guard current?.id == id else { return }
        current = pending.isEmpty ? nil : pending.removeFirst()
    }

    func performAction(id: UUID) {
        guard let notification = current, notification.id == id else { return }
        dismiss(id: id)
        notification.onAction?()
    }

    func clear() {
        pending.removeAll()
        current = nil
    }
}

struct PisaNotificationCard: View {
    let notification: PisaCardNotification
    let onDismiss: () -> Void
    let onAction: () -> Void

    var body: some View {
        HStack(alignment: .center, spacing: 12) {
            Image(systemName: icon)
                .font(.title3.weight(.semibold))
                .foregroundStyle(notification.tone.color)
                .frame(width: 36, height: 36)
                .background(notification.tone.color.opacity(0.13), in: RoundedRectangle(cornerRadius: 12))
                .accessibilityHidden(true)

            VStack(alignment: .leading, spacing: 5) {
                Text(notification.title)
                    .font(.headline)
                    .foregroundStyle(PisaTheme.text)
                    .accessibilityIdentifier("notification.title")
                Text(notification.message)
                    .font(.subheadline)
                    .foregroundStyle(PisaTheme.secondary)
                    .fixedSize(horizontal: false, vertical: true)
                if let actionTitle = notification.actionTitle, notification.onAction != nil {
                    Button(actionTitle, action: onAction)
                        .font(.subheadline.weight(.semibold))
                        .tint(PisaTheme.brand)
                        .buttonStyle(.bordered)
                        .accessibilityIdentifier("notification.action")
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.vertical, 4)

            Button(action: onDismiss) {
                Image(systemName: "xmark")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(PisaTheme.secondary)
                    .frame(width: 44, height: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("关闭通知")
            .accessibilityIdentifier("notification.dismiss")
        }
        .padding(.leading, 16)
        .padding(.trailing, 6)
        .padding(.vertical, 12)
        .nativeGlassSurface(
            in: RoundedRectangle(cornerRadius: 26, style: .continuous),
            fallbackFill: PisaTheme.canvas.opacity(0.92)
        )
        .accessibilityElement(children: .contain)
    }

    private var icon: String {
        switch notification.tone {
        case .info: "info.circle.fill"
        case .success: "checkmark.circle.fill"
        case .warning: "exclamationmark.triangle.fill"
        case .error: "xmark.circle.fill"
        }
    }
}

private struct PisaCardNotificationHost: ViewModifier {
    let center: PisaCardNotificationCenter

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.isPhoneLayoutPreview) private var phonePreview

    func body(content: Content) -> some View {
        content.overlay(alignment: .top) {
            Group {
                if let notification = center.current {
                    PisaNotificationCard(
                        notification: notification,
                        onDismiss: { center.dismiss(id: notification.id) },
                        onAction: { center.performAction(id: notification.id) }
                    )
                    .frame(maxWidth: 440)
                    .padding(.horizontal, 16)
                    .padding(.top, phonePreview ? PhoneLayoutPreview.safeArea.top + 8 : 8)
                    .id(notification.id)
                    .transition(reduceMotion ? .opacity : .move(edge: .top).combined(with: .opacity))
                    .task(id: notification.id) {
                        guard let duration = notification.duration else { return }
                        do {
                            try await Task.sleep(for: .seconds(duration))
                            try Task.checkCancellation()
                            center.dismiss(id: notification.id)
                        } catch {}
                    }
                }
            }
            .animation(reduceMotion ? .easeInOut(duration: 0.15) : .spring(response: 0.36, dampingFraction: 0.85), value: center.current?.id)
        }
    }
}

extension View {
    func pisaCardNotifications(_ center: PisaCardNotificationCenter) -> some View {
        modifier(PisaCardNotificationHost(center: center))
    }
}

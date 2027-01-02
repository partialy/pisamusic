import SwiftUI
import UIKit
import UIKit.UIGestureRecognizerSubclass

/// 用所属窗口的原生呈现控制器消费队列，上一弹窗实际关闭后才认领下一条。
struct AppDialogHost: UIViewRepresentable {
    let queue: AppDialogQueue
    let isSceneActive: Bool
    let allowsAnnouncement: Bool
    let allowsQuota: Bool
    let isGuest: Bool
    let makeDialog: (AppDialogQueue.Item) -> PisaDialog

    // 读取应用级状态，让其他窗口的认领、释放及新请求唤醒当前宿主。
    private let pending: [AppDialogQueue.Item]
    private let foregroundWindowID: UUID?
    private let active: AppDialogQueue.Delivery?

    init(queue: AppDialogQueue, isSceneActive: Bool, allowsAnnouncement: Bool, allowsQuota: Bool,
         isGuest: Bool, makeDialog: @escaping (AppDialogQueue.Item) -> PisaDialog) {
        self.queue = queue
        self.isSceneActive = isSceneActive
        self.allowsAnnouncement = allowsAnnouncement
        self.allowsQuota = allowsQuota
        self.isGuest = isGuest
        self.makeDialog = makeDialog
        pending = queue.pending
        foregroundWindowID = queue.foregroundWindowID
        active = queue.active
    }

    func makeUIView(context: Context) -> Anchor { Anchor() }

    func updateUIView(_ view: Anchor, context: Context) { view.update(self) }

    static func dismantleUIView(_ view: Anchor, coordinator: ()) { view.detach() }

    final class Anchor: UIView {
        private struct Presented {
            let delivery: AppDialogQueue.Delivery
            let dialog: PisaDialog
            let alert: UIAlertController
            var presenting = true
            var interrupted = false
            var action: Bool?
        }

        private let id = UUID()
        private var configuration: AppDialogHost?
        private var presented: Presented?
        private var updateTask: Task<Void, Never>?
        private var gainedFocus = false
        private weak var observedWindow: UIWindow?
        private lazy var interactionProbe = WindowInteractionProbe { [weak self] in self?.focusChanged() }

        func update(_ configuration: AppDialogHost) {
            self.configuration = configuration
            scheduleUpdate()
        }

        override func didMoveToWindow() {
            super.didMoveToWindow()
            NotificationCenter.default.removeObserver(self)
            observedWindow?.removeGestureRecognizer(interactionProbe)
            observedWindow = window
            if let window, let scene = window.windowScene {
                window.addGestureRecognizer(interactionProbe)
                let center = NotificationCenter.default
                center.addObserver(self, selector: #selector(focusChanged), name: UIWindow.didBecomeKeyNotification, object: window)
                center.addObserver(self, selector: #selector(windowChanged), name: UIWindow.didResignKeyNotification, object: window)
                center.addObserver(self, selector: #selector(focusChanged), name: UIScene.didActivateNotification, object: scene)
                center.addObserver(self, selector: #selector(windowChanged), name: UIScene.willDeactivateNotification, object: scene)
            }
            scheduleUpdate()
        }

        @objc private func focusChanged() {
            gainedFocus = true
            scheduleUpdate()
        }

        @objc private func windowChanged() {
            gainedFocus = false
            scheduleUpdate()
        }

        private func scheduleUpdate(after delay: Duration = .zero) {
            updateTask?.cancel()
            updateTask = Task { [weak self] in
                do { if delay > .zero { try await Task.sleep(for: delay) } }
                catch { return }
                guard !Task.isCancelled, let self else { return }
                updateTask = nil
                advance()
            }
        }

        private func advance() {
            guard let configuration else { return }
            let queue = configuration.queue
            let eligible = configuration.isSceneActive && window?.isKeyWindow == true &&
                window?.windowScene?.activationState == .foregroundActive
            queue.updateWindow(id, eligible: eligible, focused: gainedFocus)
            if eligible { gainedFocus = false }
            let ownsPresentation = eligible && queue.foregroundWindowID == id

            if let shown = presented {
                guard !shown.presenting else { return }
                if shown.alert.presentingViewController == nil && shown.alert.viewIfLoaded?.window == nil {
                    finish(shown, queue: queue)
                } else if !shown.interrupted, shown.action == nil,
                          !ownsPresentation || (!configuration.isGuest && isQuota(shown.delivery.item)) {
                    presented?.interrupted = true
                    shown.alert.dismiss(animated: false) { [weak self] in self?.scheduleUpdate() }
                } else if shown.action != nil || shown.interrupted {
                    scheduleUpdate(after: .milliseconds(120))
                }
                return
            }

            guard ownsPresentation, queue.active == nil,
                  queue.pending.contains(where: { isQuota($0) ? configuration.allowsQuota : configuration.allowsAnnouncement }),
                  let root = window?.rootViewController else { return }
            guard root.viewIfLoaded?.window === window, root.presentedViewController == nil,
                  root.transitionCoordinator == nil else {
                scheduleUpdate(after: .milliseconds(120))
                return
            }
            guard let delivery = queue.claim(windowID: id, allowsAnnouncement: configuration.allowsAnnouncement,
                                              allowsQuota: configuration.allowsQuota) else { return }
            present(delivery, dialog: configuration.makeDialog(delivery.item), from: root)
        }

        private func isQuota(_ item: AppDialogQueue.Item) -> Bool {
            if case .guestQuota = item { return true }
            return false
        }

        private func present(_ delivery: AppDialogQueue.Delivery, dialog: PisaDialog, from root: UIViewController) {
            let alert = UIAlertController(title: dialog.title, message: dialog.message, preferredStyle: .alert)
            if let title = dialog.cancelTitle {
                alert.addAction(UIAlertAction(title: title, style: .cancel) { [weak self] _ in self?.choose(false, delivery: delivery) })
            }
            alert.addAction(UIAlertAction(title: dialog.confirmTitle, style: dialog.destructive ? .destructive : .default) {
                [weak self] _ in self?.choose(true, delivery: delivery)
            })
            presented = Presented(delivery: delivery, dialog: dialog, alert: alert)
            root.present(alert, animated: true) { [weak self] in
                guard let self, presented?.delivery.id == delivery.id else { return }
                presented?.presenting = false
                scheduleUpdate()
            }
            if alert.presentingViewController == nil {
                presented = nil
                configuration?.queue.finish(delivery, interrupted: true)
                scheduleUpdate(after: .milliseconds(120))
            }
        }

        private func choose(_ confirmed: Bool, delivery: AppDialogQueue.Delivery) {
            guard presented?.delivery.id == delivery.id, presented?.interrupted == false else { return }
            presented?.action = confirmed
            scheduleUpdate()
        }

        private func finish(_ shown: Presented, queue: AppDialogQueue) {
            presented = nil
            complete(shown, queue: queue, interrupted: shown.interrupted)
            scheduleUpdate()
        }

        private func complete(_ shown: Presented, queue: AppDialogQueue, interrupted: Bool) {
            guard !interrupted else { queue.finish(shown.delivery, interrupted: true); return }
            shown.dialog.onDismiss?()
            queue.finish(shown.delivery, interrupted: false)
            if shown.action == true { shown.dialog.onConfirm() }
            else { shown.dialog.onCancel?() }
        }

        func detach() {
            updateTask?.cancel()
            NotificationCenter.default.removeObserver(self)
            observedWindow?.removeGestureRecognizer(interactionProbe)
            observedWindow = nil
            guard let queue = configuration?.queue else { return }
            configuration = nil
            queue.updateWindow(id, eligible: false)
            if let shown = presented {
                presented = nil
                shown.alert.dismiss(animated: false)
                complete(shown, queue: queue, interrupted: shown.action == nil)
            }
        }
    }
}

/// iPad 并排窗口可能都拥有场景级 key window，用最近一次交互决定弹窗的归属。
private final class WindowInteractionProbe: UIGestureRecognizer {
    private let onInteraction: () -> Void

    init(onInteraction: @escaping () -> Void) {
        self.onInteraction = onInteraction
        super.init(target: nil, action: nil)
        cancelsTouchesInView = false
        delaysTouchesBegan = false
        delaysTouchesEnded = false
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent) {
        onInteraction()
        state = .failed
    }
}

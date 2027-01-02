import Foundation
import Observation

/// 启动公告与游客配额在应用级排队，每次由一个可见窗口展示。
@Observable
@MainActor
final class AppDialogQueue {
    enum Item: Equatable {
        case announcement(StartupAnnouncement)
        case guestQuota(PlaybackFailure)

        fileprivate var isAnnouncement: Bool {
            if case .announcement = self { return true }
            return false
        }
    }

    struct Delivery: Equatable {
        let id = UUID()
        let windowID: UUID
        let item: Item
    }

    private(set) var pending: [Item] = []
    private(set) var active: Delivery?
    private(set) var foregroundWindowID: UUID?
    @ObservationIgnored private var foregroundOrder: [UUID] = []
    @ObservationIgnored private var latestAnnouncement: StartupAnnouncement?
    @ObservationIgnored private var latestQuota: PlaybackFailure?
    @ObservationIgnored private var lastSeenQuotaID: UUID?
    @ObservationIgnored private var dismissedAnnouncements: Set<String> = []

    func updateWindow(_ id: UUID, eligible: Bool, focused: Bool = false) {
        if eligible {
            if focused {
                foregroundOrder.removeAll { $0 == id }
                foregroundOrder.append(id)
            } else if !foregroundOrder.contains(id) {
                foregroundOrder.insert(id, at: 0)
            }
        } else {
            foregroundOrder.removeAll { $0 == id }
        }
        if foregroundWindowID != foregroundOrder.last { foregroundWindowID = foregroundOrder.last }
    }

    func updateAnnouncement(_ announcement: StartupAnnouncement?) {
        latestAnnouncement = announcement
        guard let announcement, !dismissedAnnouncements.contains(announcement.id) else {
            removePending(announcement: true)
            return
        }
        if case .announcement(let shown) = active?.item, shown.id == announcement.id { return }
        enqueue(.announcement(announcement))
    }

    func updateGuestQuota(_ failure: PlaybackFailure?) {
        latestQuota = failure
        guard let failure else { removePending(announcement: false); return }
        guard failure.id != lastSeenQuotaID else { return }
        lastSeenQuotaID = failure.id
        if case .guestQuota = active?.item { return }
        enqueue(.guestQuota(failure))
    }

    func claim(windowID: UUID, allowsAnnouncement: Bool, allowsQuota: Bool) -> Delivery? {
        guard active == nil, foregroundWindowID == windowID,
              let index = pending.firstIndex(where: { $0.isAnnouncement ? allowsAnnouncement : allowsQuota }) else { return nil }
        let delivery = Delivery(windowID: windowID, item: pending.remove(at: index))
        active = delivery
        return delivery
    }

    /// 离开窗口时把尚未确认的内容交回队列，取消配额提示时清理同批事件。
    func finish(_ delivery: Delivery, interrupted: Bool) {
        guard active?.id == delivery.id else { return }
        active = nil
        switch delivery.item {
        case .announcement(let announcement):
            if interrupted {
                if latestAnnouncement?.id == announcement.id { enqueue(delivery.item, first: true) }
            } else {
                dismissedAnnouncements.insert(announcement.id)
            }
        case .guestQuota:
            if interrupted, let latestQuota { enqueue(.guestQuota(latestQuota), first: true) }
            else { removePending(announcement: false) }
        }
    }

    private func enqueue(_ item: Item, first: Bool = false) {
        if let index = pending.firstIndex(where: { $0.isAnnouncement == item.isAnnouncement }) {
            if pending[index] != item { pending[index] = item }
        } else {
            pending.insert(item, at: first ? 0 : pending.endIndex)
        }
    }

    private func removePending(announcement: Bool) {
        if let index = pending.firstIndex(where: { $0.isAnnouncement == announcement }) {
            pending.remove(at: index)
        }
    }
}

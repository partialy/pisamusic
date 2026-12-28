import Observation
import SwiftUI

/// 只负责当前窗口的播放器展示及交互进度，与播放服务的状态分离。
@Observable
final class PlayerPresentationCoordinator {
    private(set) var isActive = false
    private(set) var progress: CGFloat = 0

    private let spring = Animation.spring(response: 0.48, dampingFraction: 0.72)

    func present(reduceMotion: Bool = false) {
        isActive = true
        withAnimation(reduceMotion ? nil : spring) {
            progress = 1
        }
    }

    func drag(to progress: CGFloat) {
        self.progress = min(1, max(0, progress))
    }

    func restore(reduceMotion: Bool = false) {
        withAnimation(reduceMotion ? nil : spring) {
            progress = 1
        }
    }

    func dismiss(reduceMotion: Bool = false) {
        withAnimation(reduceMotion ? nil : spring, completionCriteria: .removed) {
            progress = 0
        } completion: { [weak self] in
            guard let self, self.progress == 0 else { return }
            self.isActive = false
        }
    }
}

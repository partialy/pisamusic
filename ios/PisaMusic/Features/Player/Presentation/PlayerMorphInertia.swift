import CoreGraphics
import Foundation

/// 1:1 移植自 PM PlayerMorphInertia 的二级局部惯性追随器：
/// 卡片顶边始终 100% 紧跟主进度；底边拖尾、宽度呼吸、封面与歌名携带受限果冻惯性并最终精确归零。
final class PlayerMorphInertia {
    struct Snapshot {
        var bottomProgress: Double = 1.0
        var bottomTail: CGFloat = 0
        var widthBreathScale: CGFloat = 1.0
        var coverOffsetY: CGFloat = 0
        var titleOffsetY: CGFloat = 0
    }

    private static let maxBottomTailFraction: CGFloat = 0.10
    private static let maxDtSec: Double = 0.032
    private static let bottomStiffness: Double = 340
    private static let bottomDamping: Double = 0.86
    private static let maxBottomLag: Double = 0.045

    private static let tailStiffness: Double = 1100
    private static let tailDamping: Double = 0.92
    private static let tailDeadzone: CGFloat = 180
    private static let tailFullSpeed: CGFloat = 2200
    private static let tailImpulseGain: CGFloat = 2.75

    private static let widthStiffness: Double = 280
    private static let widthDamping: Double = 0.85
    private static let maxWidthBreath: Double = 0.011

    private static let coverStiffness: Double = 380
    private static let coverDamping: Double = 0.84
    private static let maxCoverOffset: CGFloat = 5.0

    private static let titleStiffness: Double = 310
    private static let titleDamping: Double = 0.84
    private static let maxTitleOffset: CGFloat = 3.5

    private static let inertiaToPtScale: CGFloat = 110

    private var bottomPos: Double = 1
    private var bottomVel: Double = 0
    private var bottomTailPos: Double = 0
    private var bottomTailVel: Double = 0
    private var maxBottomTail: CGFloat = 0
    private var coverLagPos: Double = 1
    private var coverLagVel: Double = 0
    private var titleLagPos: Double = 1
    private var titleLagVel: Double = 0
    private var widthScale: Double = 1
    private var widthVel: Double = 0
    private var lastTargetP: Double = 1
    private var smoothedTargetVel: Double = 0

    func reset(progress: Double) {
        let p = min(1, max(0, progress))
        bottomPos = p
        bottomVel = 0
        bottomTailPos = 0
        bottomTailVel = 0
        maxBottomTail = 0
        coverLagPos = p
        coverLagVel = 0
        titleLagPos = p
        titleLagVel = 0
        widthScale = 1
        widthVel = 0
        lastTargetP = p
        smoothedTargetVel = 0
    }

    func triggerBottomTailImpulse(downwardVelocity: CGFloat, miniHeight: CGFloat) {
        let safeMiniH = max(1, miniHeight)
        let cap = safeMiniH * Self.maxBottomTailFraction
        maxBottomTail = cap
        let normSpeed = min(1, max(0, (downwardVelocity - Self.tailDeadzone) / (Self.tailFullSpeed - Self.tailDeadzone)))
        guard normSpeed > 0 else { return }
        let omega = sqrt(Self.tailStiffness)
        let impulseVel = Double(normSpeed * cap * Self.tailImpulseGain) * omega
        bottomTailVel = max(bottomTailVel, impulseVel)
    }

    func step(targetProgress: Double, dtSec: Double) -> Snapshot {
        let target = min(1, max(0, targetProgress))
        let dt = min(Self.maxDtSec, max(0.001, dtSec))

        let instVel = (target - lastTargetP) / dt
        lastTargetP = target
        smoothedTargetVel += (instVel - smoothedTargetVel) * min(1, max(0, dt * 14))

        let (nextBottom, nextBottomVel) = stepSpring(
            pos: bottomPos, vel: bottomVel, target: target,
            stiffness: Self.bottomStiffness, dampingRatio: Self.bottomDamping, dt: dt
        )
        bottomPos = min(min(1, target + Self.maxBottomLag), max(max(0, target - Self.maxBottomLag), nextBottom))
        bottomVel = nextBottomVel

        let tailCap = Double(maxBottomTail > 0 ? maxBottomTail : 58 * Self.maxBottomTailFraction)
        let (nextTail, nextTailVel) = stepSpring(
            pos: bottomTailPos, vel: bottomTailVel, target: 0,
            stiffness: Self.tailStiffness, dampingRatio: Self.tailDamping, dt: dt
        )
        bottomTailPos = min(tailCap, max(0, nextTail))
        bottomTailVel = (nextTail <= 0 && nextTailVel < 0) ? 0 : nextTailVel

        let desiredWidth = min(1 + Self.maxWidthBreath, max(1 - Self.maxWidthBreath, 1 + (-smoothedTargetVel * 0.0032)))
        let (nextWidth, nextWidthVel) = stepSpring(
            pos: widthScale, vel: widthVel, target: desiredWidth,
            stiffness: Self.widthStiffness, dampingRatio: Self.widthDamping, dt: dt
        )
        widthScale = min(1 + Self.maxWidthBreath, max(1 - Self.maxWidthBreath, nextWidth))
        widthVel = nextWidthVel

        let (nextCover, nextCoverVel) = stepSpring(
            pos: coverLagPos, vel: coverLagVel, target: target,
            stiffness: Self.coverStiffness, dampingRatio: Self.coverDamping, dt: dt
        )
        coverLagPos = min(1, max(0, nextCover))
        coverLagVel = nextCoverVel
        let coverOffsetY = min(Self.maxCoverOffset, max(-Self.maxCoverOffset, CGFloat(target - coverLagPos) * Self.inertiaToPtScale))

        let (nextTitle, nextTitleVel) = stepSpring(
            pos: titleLagPos, vel: titleLagVel, target: target,
            stiffness: Self.titleStiffness, dampingRatio: Self.titleDamping, dt: dt
        )
        titleLagPos = min(1, max(0, nextTitle))
        titleLagVel = nextTitleVel
        let titleOffsetY = min(Self.maxTitleOffset, max(-Self.maxTitleOffset, CGFloat(target - titleLagPos) * Self.inertiaToPtScale))

        return Snapshot(
            bottomProgress: bottomPos,
            bottomTail: CGFloat(bottomTailPos),
            widthBreathScale: CGFloat(widthScale),
            coverOffsetY: coverOffsetY,
            titleOffsetY: titleOffsetY
        )
    }

    func isSettled(targetProgress: Double) -> Bool {
        let target = min(1, max(0, targetProgress))
        return abs(bottomPos - target) < 0.0015 &&
            abs(bottomVel) < 0.01 &&
            abs(bottomTailPos) < 0.3 &&
            abs(bottomTailVel) < 4 &&
            abs(coverLagPos - target) < 0.0015 &&
            abs(coverLagVel) < 0.01 &&
            abs(titleLagPos - target) < 0.0015 &&
            abs(titleLagVel) < 0.01 &&
            abs(widthScale - 1) < 0.0005 &&
            abs(widthVel) < 0.005 &&
            abs(smoothedTargetVel) < 0.01
    }

    private func stepSpring(
        pos: Double,
        vel: Double,
        target: Double,
        stiffness: Double,
        dampingRatio: Double,
        dt: Double
    ) -> (Double, Double) {
        let omega = sqrt(stiffness)
        let damping = 2 * dampingRatio * omega
        let subSteps = dt > 0.012 ? 2 : 1
        let subDt = dt / Double(subSteps)
        var p = pos
        var v = vel
        for _ in 0..<subSteps {
            let acc = -stiffness * (p - target) - damping * v
            v += acc * subDt
            p += v * subDt
        }
        return (p, v)
    }
}

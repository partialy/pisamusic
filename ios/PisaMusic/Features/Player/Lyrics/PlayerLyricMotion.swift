import Foundation

/// 与 Android FastOutSlowInBezier / LyricV2ScrollController 使用相同物理参数。
nonisolated enum PlayerLyricMotionMath {
    static func clamp(_ value: Double, _ lower: Double = 0, _ upper: Double = 1) -> Double {
        min(upper, max(lower, value))
    }

    static func smooth(_ value: Double) -> Double {
        let t = clamp(value)
        return t * t * (3 - 2 * t)
    }

    static func easeOutCubic(_ value: Double) -> Double {
        let t = 1 - clamp(value)
        return 1 - t * t * t
    }

    /// Material FastOutSlowIn (0.4, 0, 0.2, 1)，先求解贝塞尔 x，再取 y。
    static func followBezier(_ fraction: Double) -> Double {
        if fraction <= 0 { return 0 }
        if fraction >= 1 { return 1 }
        func x(_ u: Double) -> Double {
            let v = 1 - u
            return 1.2 * v * v * u + 0.6 * v * u * u + u * u * u
        }
        func derivative(_ u: Double) -> Double {
            let v = 1 - u
            return 1.2 * v * v - 1.2 * v * u + 2.4 * u * u
        }
        var u = fraction
        for _ in 0..<6 {
            let error = x(u) - fraction
            if abs(error) < 0.00001 { return 3 * (1 - u) * u * u + u * u * u }
            let d = derivative(u)
            if abs(d) < 0.00001 { break }
            u = clamp(u - error / d)
        }
        var lo = 0.0
        var hi = 1.0
        for _ in 0..<12 {
            let mid = (lo + hi) * 0.5
            if x(mid) < fraction { lo = mid } else { hi = mid }
        }
        u = (lo + hi) * 0.5
        return 3 * (1 - u) * u * u + u * u * u
    }

    static func glyphLift(at time: Double, start: Double, maximum: Double = 1.5) -> Double {
        let t = clamp((time - start) / 0.7)
        return -maximum * (1 - (1 - t) * (1 - t))
    }

    static func highlight(at time: Double, start: Double, end: Double, attack: Double = 0.09, release: Double = 0.14)
        -> Double
    {
        let attack = max(0.001, min(attack, max(0.001, end - start) / 2))
        return smooth((time - start) / attack) * (1 - smooth((time - end) / max(0.001, release)))
    }

    static func wave(_ distance: Double) -> Double {
        abs(distance) < 2 ? 0.5 * (1 + cos(.pi * abs(distance) / 2)) : 0
    }
}

nonisolated struct PlayerLyricFollowCurve {
    private(set) var value = 0.0
    private(set) var velocity = 0.0
    private(set) var target = 0.0
    private(set) var active = false
    private var initial = 0.0
    private var elapsed = 0.0
    private var correction = 0.0
    private let duration = 0.7

    mutating func snap(_ position: Double) {
        value = position
        target = position
        initial = position
        velocity = 0
        elapsed = 0
        correction = 0
        active = false
    }

    mutating func start(from: Double, to: Double, velocity incoming: Double) {
        initial = from
        value = from
        target = to
        elapsed = 0
        guard abs(to - from) >= 0.00001 || abs(incoming) >= 0.001 else {
            snap(to)
            return
        }
        correction = incoming - (to - from) * PlayerLyricMotionMath.followBezier(0.001 / duration) / 0.001
        velocity = incoming
        active = true
    }

    mutating func step(_ dt: Double) {
        guard active, dt > 0 else { return }
        elapsed += dt
        let t = min(1, elapsed / duration)
        guard t < 1 else {
            snap(target)
            return
        }
        let span = target - initial
        let remaining = 1 - t
        value =
            initial + span * PlayerLyricMotionMath.followBezier(t) + correction * duration * t * remaining * remaining
        let lo = max(0, t - 0.001)
        let hi = min(1, t + 0.001)
        let native =
            span * (PlayerLyricMotionMath.followBezier(hi) - PlayerLyricMotionMath.followBezier(lo))
            / ((hi - lo) * duration)
        velocity = native + correction * remaining * (1 - 3 * t)
    }
}

private nonisolated struct PlayerLyricEmphasisSpring {
    var value: Double
    var target: Double
    var velocity = 0.0
    var settled: Bool { value == target && velocity == 0 }

    mutating func step(_ dt: Double) {
        guard !settled else { return }
        let duration = min(0.032, dt)
        let count = duration > 0.016 ? 2 : 1
        let sub = duration / Double(count)
        for _ in 0..<count {
            velocity += (-225 * (value - target) - 24 * velocity) * sub
            value += velocity * sub
        }
        if abs(target - value) <= 0.0008 && abs(velocity) <= 0.003 {
            value = target
            velocity = 0
        }
    }
}

/// 焦点行领跑，上方按距离递减直推，下方 240Hz 耦合弹簧逐行传导。
nonisolated final class PlayerLyricScrollMotion {
    private var curve = PlayerLyricFollowCurve()
    private var positions: [Double] = []
    private var velocities: [Double] = []
    private var emphasizes: [Int: PlayerLyricEmphasisSpring] = [:]
    private var first = 0
    private var end = 0
    private var base = 0.0
    private var focus = -1
    private var selected = -1
    private var chainActive = false

    var active: Bool { curve.active || chainActive || emphasizes.values.contains { !$0.settled } }
    var anchor: Int { max(0, Int(base.rounded())) }

    func snap(focus index: Int, selected nextSelected: Int, count: Int, radius: Int) {
        guard count > 0 else {
            focus = -1
            positions = []
            velocities = []
            emphasizes = [:]
            return
        }
        let index = min(count - 1, max(0, index))
        base = Double(index)
        focus = index
        selected = nextSelected
        chainActive = false
        positions = Array(repeating: base, count: count)
        velocities = Array(repeating: 0, count: count)
        first = max(0, index - radius)
        end = min(count, index + radius + 1)
        emphasizes.removeAll(keepingCapacity: true)
        curve.snap(base)
    }

    func target(focus index: Int, selected nextSelected: Int, count: Int, radius: Int, animated: Bool) {
        guard count > 0 else { return }
        let index = min(count - 1, max(0, index))
        if !animated || focus < 0 || positions.count != count {
            snap(focus: index, selected: nextSelected, count: count, radius: radius)
            return
        }
        if index == focus, nextSelected == selected { return }
        let delta = Double(index) - base
        if abs(delta) > 10 {
            base = PlayerLyricMotionMath.clamp(Double(index) - (delta > 0 ? 6 : -6), 0, Double(count - 1))
            for i in first..<end {
                positions[i] = base
                velocities[i] = 0
            }
            chainActive = false
            curve.snap(base)
        }
        let from = max(0, min(index, anchor) - radius - 4)
        let until = min(count, max(index, anchor) + radius + 5)
        for i in from..<until where i < first || i >= end {
            positions[i] = base
            velocities[i] = 0
        }
        first = from
        end = until
        let scrollVelocity = curve.active ? curve.velocity : 0
        if focus != index && scrollVelocity != 0 {
            for i in first..<end {
                velocities[i] += (followShare(i, focus) - followShare(i, index)) * scrollVelocity
                if abs(velocities[i]) > 0.002 { chainActive = true }
            }
        }
        focus = index
        if abs(Double(index) - curve.target) > 0.0001 || (!curve.active && abs(Double(index) - base) > 0.0001) {
            curve.start(from: base, to: Double(index), velocity: scrollVelocity)
        }
        let previous = selected
        selected = nextSelected
        emphasizes = emphasizes.filter { abs($0.key - index) <= 24 }
        for i in first..<end {
            var state = emphasizes[i] ?? .init(value: i == previous ? 1 : 0, target: i == previous ? 1 : 0)
            state.target = i == selected ? 1 : 0
            emphasizes[i] = state
        }
    }

    func position(for index: Int) -> Double {
        index >= first && index < end ? positions[index] : base
    }

    func emphasis(for index: Int) -> Double {
        if let spring = emphasizes[index] { return PlayerLyricMotionMath.clamp(spring.value, 0, 1.15) }
        return index == selected ? 1 : 0
    }

    func step(_ time: Double) {
        guard time > 0, focus >= 0 else { return }
        let dt = min(0.05, time)
        if curve.active {
            curve.step(dt)
            let delta = curve.value - base
            base = curve.value
            if delta != 0 {
                for i in first..<end {
                    positions[i] += delta * followShare(i, focus)
                    positions[i] = base - PlayerLyricMotionMath.clamp(base - positions[i], -24, 24)
                    if abs(positions[i] - base) > 0.0008 || abs(velocities[i]) > 0.002 { chainActive = true }
                }
            }
        }
        if chainActive && end > first {
            let steps = max(1, Int(ceil(dt * 240)))
            let sub = dt / Double(steps)
            for _ in 0..<steps {
                let lower = max(first, focus + 1)
                if lower < end {
                    for i in stride(from: end - 1, through: lower, by: -1) {
                        integrate(
                            i, target: base + (i > first ? positions[i - 1] - base : 0) * 0.65, dt: sub, upward: false)
                    }
                }
                if focus >= first && focus < end { integrate(focus, target: base, dt: sub, upward: false) }
                let upper = min(focus, end)
                if first < upper {
                    for i in first..<upper {
                        integrate(
                            i, target: base + (i + 1 < end ? positions[i + 1] - base : 0) * 0.65, dt: sub, upward: true)
                    }
                }
                let squeeze = min(focus - 1, end - 2)
                if squeeze >= first {
                    for i in stride(from: squeeze, through: first, by: -1) where positions[i] < positions[i + 1] - 0.28
                    {
                        positions[i] = positions[i + 1] - 0.28
                        velocities[i] = max(velocities[i], velocities[i + 1])
                    }
                }
            }
            chainActive = (first..<end).contains { abs(positions[$0] - base) > 0.0008 || abs(velocities[$0]) > 0.002 }
            if !chainActive {
                for i in first..<end {
                    positions[i] = base
                    velocities[i] = 0
                }
            }
        }
        for i in Array(emphasizes.keys) {
            emphasizes[i]?.step(dt)
        }
    }

    private func followShare(_ index: Int, _ focus: Int) -> Double {
        if focus < 0 || index > focus { return 0 }
        if index == focus { return 1 }
        return max(0.25, 0.72 - Double(focus - index - 1) * 0.14)
    }

    private func integrate(_ i: Int, target: Double, dt: Double, upward: Bool) {
        let response = max(0.35, 1 - Double(abs(i - focus)) * 0.25)
        let k = 100 * response
        let c = (upward ? 14.0 : 13.5) * pow(response, 0.3)
        velocities[i] += (-k * (positions[i] - target) - c * velocities[i]) * dt
        positions[i] += velocities[i] * dt
        let offset = positions[i] - base
        if abs(offset) > 24 {
            positions[i] = base + PlayerLyricMotionMath.clamp(offset, -24, 24)
            velocities[i] = 0
        }
    }
}

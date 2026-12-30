import CoreGraphics
import Foundation

/// 1:1 移植自 PM PlayerJellySpringMath 的单组件双布局连续形变物理引擎：
/// - 真实卡片高度比 r = H / h 驱动自适应单行收拢系数 d；
/// - 3.6h → 1.4h 内封面、歌名与右侧控件提前排成单行并锚定卡片顶边；
/// - 1.4h → 1.0h 内锁定单行只收底边，配合快甩速度拖尾柔和落位至迷你条。
enum PlayerJellySpringMath {
    private static let fallbackTravelFraction: CGFloat = 0.75
    private static let releaseProjectionSec: Double = 0.14
    private static let maxProgressVelocity: Double = 8.0

    struct JellySpringParams: Equatable {
        let stiffness: Double
        let dampingRatio: Double
    }

    // 收起使用临界阻尼，其他方向保留弹簧回弹。
    static let expandSpring = JellySpringParams(stiffness: 145, dampingRatio: 0.90)
    static let collapseSpring = JellySpringParams(stiffness: 280, dampingRatio: 1.0)
    static let restoreSpring = JellySpringParams(stiffness: 240, dampingRatio: 0.88)

    struct SpringState {
        let value: Double
        let velocity: Double
    }

    struct MorphFrame {
        let progress: Double
        let collapseAmount: Double
        let heightRatio: Double
        let dockProgress: Double
        let cardBounds: CGRect
        let cardCornerRadius: CGFloat
        let pressLiftScale: CGFloat
        let hasSharedCover: Bool
        let coverBounds: CGRect?
        let coverCornerRadius: CGFloat
        let hasSharedTitle: Bool
        let titleLeft: CGFloat
        let titleCenterY: CGFloat
        let titleScale: CGFloat
        let availableTitleWidth: CGFloat
        let artistSubtitleAlpha: Double
        let artistSuffixAlpha: Double
        // 分层退场（纯进度函数，倒拖自动倒放）
        let reflectionAlpha: Double
        let bottomUtilityAlpha: Double
        let volumeAlpha: Double
        let transportAlpha: Double
        let progressBarAlpha: Double
        let moreButtonAlpha: Double
        let sideCoversReveal: Double
        let topChromeAlpha: Double
        let lyricsBodyAlpha: Double
        let surfaceBlend: Double
        let playerBackgroundAlpha: Double
        let controlsAlpha: Double
        let controlsScale: CGFloat
        let controlsOffsetX: CGFloat
        let controlsTopY: CGFloat
    }

    /// 解析阻尼谐振子求解：从 start 到 target 随时间 timeSec 的位移与速度。
    static func sampleSpring(
        start: Double,
        target: Double,
        initialVelocity: Double,
        timeSec: Double,
        params: JellySpringParams
    ) -> SpringState {
        guard timeSec > 0 else { return SpringState(value: start, velocity: initialVelocity) }
        let x0 = start - target
        let omega0 = sqrt(params.stiffness)
        let zeta = params.dampingRatio

        let displacement: Double
        let velocity: Double

        if zeta < 1.0 {
            let omegaD = omega0 * sqrt(1.0 - zeta * zeta)
            let decay = exp(-zeta * omega0 * timeSec)
            let cosTerm = cos(omegaD * timeSec)
            let sinTerm = sin(omegaD * timeSec)
            let c1 = x0
            let c2 = (initialVelocity + zeta * omega0 * x0) / omegaD
            displacement = decay * (c1 * cosTerm + c2 * sinTerm)
            velocity = decay * (
                (-zeta * omega0 * c1 + omegaD * c2) * cosTerm +
                (-zeta * omega0 * c2 - omegaD * c1) * sinTerm
            )
        } else if zeta == 1.0 {
            let decay = exp(-omega0 * timeSec)
            let c1 = x0
            let c2 = initialVelocity + omega0 * x0
            displacement = decay * (c1 + c2 * timeSec)
            velocity = decay * (c2 - omega0 * (c1 + c2 * timeSec))
        } else {
            let root = sqrt(zeta * zeta - 1.0)
            let r1 = -omega0 * (zeta - root)
            let r2 = -omega0 * (zeta + root)
            let c2 = (initialVelocity - r1 * x0) / (r2 - r1)
            let c1 = x0 - c2
            let e1 = exp(r1 * timeSec)
            let e2 = exp(r2 * timeSec)
            displacement = c1 * e1 + c2 * e2
            velocity = c1 * r1 * e1 + c2 * r2 * e2
        }

        return SpringState(value: target + displacement, velocity: velocity)
    }

    static func computeTravelDistance(
        fullTop: CGFloat,
        miniTop: CGFloat,
        containerHeight: CGFloat,
        minValidTravel: CGFloat = 120
    ) -> CGFloat {
        let raw = miniTop - fullTop
        if raw >= minValidTravel {
            return raw
        }
        return max(1, containerHeight * fallbackTravelFraction)
    }

    static func progressFromFingerDrag(
        startProgress: Double,
        dragDeltaY: CGFloat,
        travelDistance: CGFloat
    ) -> Double {
        let d = max(1, travelDistance)
        return min(1, max(0, startProgress - Double(dragDeltaY / d)))
    }

    static func velocityToProgressVelocity(
        velocityY: CGFloat,
        travelDistance: CGFloat
    ) -> Double {
        let d = max(1, travelDistance)
        return min(maxProgressVelocity, max(-maxProgressVelocity, Double(-velocityY / d)))
    }

    static func decideReleaseTarget(
        progress: Double,
        velocityY: CGFloat,
        travelDistance: CGFloat,
        stationaryThreshold: CGFloat = 140,
        dismissProgressThreshold: Double = 0.5
    ) -> Double {
        let p = min(1, max(0, progress))
        if abs(velocityY) < stationaryThreshold {
            return p < dismissProgressThreshold ? 0 : 1
        }
        let projected = p + velocityToProgressVelocity(velocityY: velocityY, travelDistance: travelDistance) * releaseProjectionSec
        return projected < dismissProgressThreshold ? 0 : 1
    }

    static func evaluateMorphFrame(
        progress: Double,
        fullRect: CGRect,
        miniRect: CGRect,
        screenCornerRadius: CGFloat,
        miniCornerRadius: CGFloat,
        playerCoverRect: CGRect?,
        miniCoverRect: CGRect?,
        playerCoverRadius: CGFloat,
        miniCoverRadius: CGFloat,
        initialPressScale: CGFloat = 1.0,
        playerTitleRect: CGRect?,
        miniTitleRect: CGRect?,
        playerTitleFontSize: CGFloat,
        miniTitleFontSize: CGFloat = 15,
        controlsSize: CGSize,
        controlsRightInset: CGFloat,
        controlsTopLocalY: CGFloat,
        controlsGapToTitle: CGFloat = 8,
        controlsSlideDistance: CGFloat = 24,
        coverTitleGap: CGFloat = 11,
        collisionBuffer: CGFloat = 28,
        bottomProgress: Double,
        bottomTail: CGFloat,
        widthBreathScale: CGFloat,
        coverInertiaOffsetY: CGFloat,
        titleInertiaOffsetY: CGFloat
    ) -> MorphFrame {
        let p = min(1, max(0, progress))
        let c = 1.0 - p
        let dockInertia = CGFloat(smoothStep(range(p, 0.0, 0.10)))
        let effectiveBottomProgress = lerp(CGFloat(p), CGFloat(min(1, max(0, bottomProgress))), dockInertia)
        let midEnvelope = max(0, min(1, sin(c * .pi)))

        // 展开起步承接迷你条实际按压缩放并顺滑抬起。
        let pressLiftScale: CGFloat
        if initialPressScale < 0.999 {
            pressLiftScale = lerp(initialPressScale, 1.0, CGFloat(smoothStep(range(p, 0, 0.16))))
        } else {
            pressLiftScale = 1.0
        }

        // 外框：顶边 100% 跟手，底边携滞后与快甩拖尾，宽度中段轻呼吸。
        let baseLeft = lerp(fullRect.minX, miniRect.minX, CGFloat(c))
        let baseRight = lerp(fullRect.maxX, miniRect.maxX, CGFloat(c))
        let baseW = max(1, baseRight - baseLeft)
        let centerX = (baseLeft + baseRight) * 0.5
        let effectiveBreath = 1.0 + (widthBreathScale - 1.0) * CGFloat(midEnvelope)
        let halfW = baseW * effectiveBreath * 0.5
        let cardTop = lerp(fullRect.minY, miniRect.minY, CGFloat(c))
        let rawBottom = lerp(miniRect.maxY, fullRect.maxY, effectiveBottomProgress) + max(0, bottomTail) * dockInertia
        let cardBottom = max(cardTop + max(1, miniRect.height), rawBottom)
        let cardBounds = CGRect(x: centerX - halfW, y: cardTop, width: halfW * 2, height: cardBottom - cardTop)

        // 高度比驱动自适应单行收拢系数 d。
        let miniH = max(1, miniRect.height)
        let maxR = max(1.1, fullRect.height / miniH)
        let upperR = max(2.0, min(3.6, maxR * 0.65))
        let lowerR = max(1.1, min(1.4, upperR - 0.4))
        let heightRatio = Double(cardBounds.height / miniH)
        let d = 1.0 - smoothStep(range(heightRatio, Double(lowerR), Double(upperR)))

        // 圆角：0..0.14 迅速过渡至屏幕圆角，后续平滑收拢至迷你胶囊圆角。
        let cardCornerRadius: CGFloat
        if c <= 0.001 {
            cardCornerRadius = 0
        } else if c < 0.14 {
            cardCornerRadius = CGFloat(smoothStep(range(c, 0, 0.14))) * screenCornerRadius
        } else {
            cardCornerRadius = lerp(screenCornerRadius, miniCornerRadius, CGFloat(range(c, 0.14, 1.0)))
        }

        // 共享封面插值。
        let hasSharedCover = playerCoverRect != nil && miniCoverRect != nil &&
            (playerCoverRect?.width ?? 0) > 1 && (miniCoverRect?.width ?? 0) > 1
        let coverBounds: CGRect?
        let coverCornerRadius: CGFloat
        if let pCover = playerCoverRect, let mCover = miniCoverRect, hasSharedCover {
            let endScale = min(1.5, max(0.05, mCover.width / pCover.width))
            let screenScale = lerp(1.0, endScale, CGFloat(c))
            let coverScale = lerp(screenScale, endScale, CGFloat(d))
            let cw = pCover.width * coverScale
            let ch = pCover.height * coverScale

            let screenLeft = lerp(pCover.minX, mCover.minX, CGFloat(c))
            let screenTop = lerp(pCover.minY, mCover.minY, CGFloat(c))
            let rowCoverLeft = cardBounds.minX + (mCover.minX - miniRect.minX)
            let rowCoverTop = cardBounds.minY + (mCover.minY - miniRect.minY)
            let cx = lerp(screenLeft, rowCoverLeft, CGFloat(d))
            let cy = lerp(screenTop, rowCoverTop, CGFloat(d)) + coverInertiaOffsetY * CGFloat(midEnvelope)
            coverBounds = CGRect(x: cx, y: cy, width: cw, height: ch)
            let screenRadius = lerp(playerCoverRadius, miniCoverRadius, CGFloat(c))
            coverCornerRadius = max(0, lerp(screenRadius, miniCoverRadius, CGFloat(d)))
        } else {
            coverBounds = nil
            coverCornerRadius = 0
        }

        // 右侧迷你按钮锚定 cardTop，随 d 滑入。
        let controlsAlpha = smoothStep(range(d, 0.38, 0.90))
        let controlsScale = lerp(0.88, 1.0, CGFloat(smoothStep(range(d, 0.38, 0.94))))
        let controlsOffsetX = CGFloat(1.0 - smoothStep(range(d, 0.38, 0.94))) * controlsSlideDistance
        let controlsTopY = cardBounds.minY + controlsTopLocalY

        // 共享单一主歌名全程可见，避让封面与右侧按钮。
        let hasSharedTitle = playerTitleRect != nil && miniTitleRect != nil &&
            playerTitleFontSize > 1 && miniTitleFontSize > 1
        let titleScale: CGFloat
        let titleCenterY: CGFloat
        let titleLeft: CGFloat
        let availableTitleWidth: CGFloat
        let artistSubtitleAlpha: Double
        let artistSuffixAlpha: Double
        if let pTitle = playerTitleRect, let mTitle = miniTitleRect, hasSharedTitle {
            let endScale = min(1.2, max(0.55, miniTitleFontSize / playerTitleFontSize))
            let screenScale = lerp(1.0, endScale, CGFloat(c))
            titleScale = lerp(screenScale, endScale, CGFloat(d))

            let screenMidY = lerp(pTitle.minY + playerTitleFontSize * 0.6, mTitle.midY, CGFloat(c))
            let rowMidY = cardBounds.minY + (mTitle.midY - miniRect.minY)
            titleCenterY = lerp(screenMidY, rowMidY, CGFloat(d)) + titleInertiaOffsetY * CGFloat(midEnvelope)

            let screenLeft = lerp(pTitle.minX, mTitle.minX, CGFloat(c))
            let rowTitleLeft = cardBounds.minX + (mTitle.minX - miniRect.minX)
            let rawLeft = lerp(screenLeft, rowTitleLeft, CGFloat(d))
            if let cb = coverBounds, d < 0.999 {
                let estTitleTop = titleCenterY - playerTitleFontSize * titleScale * 0.55
                let verticalGap = estTitleTop - cb.maxY
                let proximityAvoid = collisionBuffer > 0
                    ? smoothStep(range(Double(collisionBuffer - verticalGap), 0, Double(collisionBuffer)))
                    : (verticalGap < 0 ? 1.0 : 0.0)
                let avoidWeight = max(proximityAvoid, smoothStep(range(d, 0.20, 0.72)))
                let safeLeft = cb.maxX + coverTitleGap
                titleLeft = max(rawLeft, lerp(rawLeft, safeLeft, CGFloat(avoidWeight)))
            } else {
                titleLeft = rawLeft
            }

            let fullRightLimit = cardBounds.maxX - max(0, controlsRightInset)
            let controlsLeftEdge = cardBounds.maxX - controlsRightInset - controlsSize.width * controlsScale
            let dockedRightLimit = controlsSize.width > 0 ? controlsLeftEdge - controlsGapToTitle : fullRightLimit
            let rightLimit = lerp(fullRightLimit, dockedRightLimit, CGFloat(smoothStep(range(d, 0.22, 0.62))))
            availableTitleWidth = max(1, rightLimit - titleLeft)

            artistSubtitleAlpha = 1.0 - smoothStep(range(c, 0.36, 0.66))
            artistSuffixAlpha = smoothStep(range(d, 0.48, 0.94))
        } else {
            titleScale = 1
            titleCenterY = 0
            titleLeft = 0
            availableTitleWidth = 0
            artistSubtitleAlpha = 1
            artistSuffixAlpha = 0
        }

        // 单一连续表面混合：尾段让出玻璃透明度无缝落回液态玻璃迷你条。
        let surfaceBlend = smoothStep(range(d, 0.16, 0.90))
        let playerBackgroundAlpha = 1.0 - smoothStep(range(d, 0.62, 1.0))

        // 分层退场曲线
        let reflectionAlpha = 1.0 - smoothStep(range(c, 0.06, 0.30))
        let bottomUtilityAlpha = 1.0 - smoothStep(range(c, 0.08, 0.24))
        let volumeAlpha = 1.0 - smoothStep(range(c, 0.12, 0.28))
        let transportAlpha = 1.0 - smoothStep(range(c, 0.16, 0.34))
        let progressBarAlpha = 1.0 - smoothStep(range(c, 0.20, 0.38))
        let moreButtonAlpha = 1.0 - smoothStep(range(c, 0.15, 0.42))
        let sideCoversReveal = 1.0 - smoothStep(range(c, 0.30, 0.65))
        let topChromeAlpha = 1.0 - smoothStep(range(c, 0.30, 0.65))
        let lyricsBodyAlpha = 1.0 - smoothStep(range(c, 0.08, 0.42))

        return MorphFrame(
            progress: p,
            collapseAmount: c,
            heightRatio: heightRatio,
            dockProgress: d,
            cardBounds: cardBounds,
            cardCornerRadius: max(0, cardCornerRadius),
            pressLiftScale: pressLiftScale,
            hasSharedCover: hasSharedCover,
            coverBounds: coverBounds,
            coverCornerRadius: coverCornerRadius,
            hasSharedTitle: hasSharedTitle,
            titleLeft: titleLeft,
            titleCenterY: titleCenterY,
            titleScale: titleScale,
            availableTitleWidth: availableTitleWidth,
            artistSubtitleAlpha: artistSubtitleAlpha,
            artistSuffixAlpha: artistSuffixAlpha,
            reflectionAlpha: reflectionAlpha,
            bottomUtilityAlpha: bottomUtilityAlpha,
            volumeAlpha: volumeAlpha,
            transportAlpha: transportAlpha,
            progressBarAlpha: progressBarAlpha,
            moreButtonAlpha: moreButtonAlpha,
            sideCoversReveal: sideCoversReveal,
            topChromeAlpha: topChromeAlpha,
            lyricsBodyAlpha: lyricsBodyAlpha,
            surfaceBlend: surfaceBlend,
            playerBackgroundAlpha: playerBackgroundAlpha,
            controlsAlpha: controlsAlpha,
            controlsScale: controlsScale,
            controlsOffsetX: controlsOffsetX,
            controlsTopY: controlsTopY
        )
    }

    private static func range(_ value: Double, _ start: Double, _ end: Double) -> Double {
        guard end > start else { return value >= end ? 1.0 : 0.0 }
        return min(1.0, max(0.0, (value - start) / (end - start)))
    }

    private static func lerp(_ a: CGFloat, _ b: CGFloat, _ t: CGFloat) -> CGFloat {
        a + (b - a) * t
    }

    private static func smoothStep(_ t: Double) -> Double {
        let c = min(1.0, max(0.0, t))
        return c * c * (3.0 - 2.0 * c)
    }
}

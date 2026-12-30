package cn.partialy.pm.ui.player

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * 单组件双布局连续形变引擎（纯 Kotlin，可单测）：
 * - 以真实卡片高度比 r = H / h 驱动自适应单行收拢系数 d；
 * - 整个过程中卡片、封面、歌名始终只有一份可见内容，杜绝双层叠加与文字闪空；
 * - 3.6h → 1.4h 内封面、基线歌名与右侧控件提前排成单行并锚定卡片顶边；
 * - 1.4h → 1.0h 内内部布局稳定，卡片底边携速度拖尾继续柔和收缩至真实 mini 高度。
 */
internal object PlayerJellySpringMath {

    private const val FALLBACK_TRAVEL_FRACTION: Float = 0.75f
    private const val RELEASE_PROJECTION_SEC: Float = 0.14f
    private const val MAX_PROGRESS_VELOCITY: Float = 8f

    data class JellySpringParams(
        val stiffness: Float,
        val dampingRatio: Float,
    ) {
        init {
            require(stiffness > 0f) { "stiffness must be > 0" }
            require(dampingRatio > 0f) { "dampingRatio must be > 0" }
        }
    }

    // 舒展起势：145/0.90 理论 50%≈132ms、90%≈283ms、99%≈426ms。
    val EXPAND_SPRING = JellySpringParams(stiffness = 145f, dampingRatio = 0.90f)
    // 对齐参考视频的收起下拉过冲回弹：约 227ms 抵线、294ms 下探峰值、470ms 丝滑回正。
    val COLLAPSE_SPRING = JellySpringParams(stiffness = 260f, dampingRatio = 0.75f)
    val RESTORE_SPRING = JellySpringParams(stiffness = 240f, dampingRatio = 0.88f)

    data class RectBounds(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    ) {
        val width: Float get() = (right - left).coerceAtLeast(1f)
        val height: Float get() = (bottom - top).coerceAtLeast(1f)
        val centerX: Float get() = (left + right) * 0.5f
        val centerY: Float get() = (top + bottom) * 0.5f
    }

    data class SpringState(
        val value: Float,
        val velocity: Float,
    )

    data class MorphFrame(
        val progress: Float,
        val collapseAmount: Float,
        val heightRatio: Float,
        val dockProgress: Float,
        val cardBounds: RectBounds,
        val cardCornerRadiusPx: Float,
        val cardElevationPx: Float,
        val pressLiftScale: Float,
        val vinylRingAlpha: Float,
        val hasSharedCover: Boolean,
        val coverBounds: RectBounds?,
        val coverScale: Float,
        val coverCornerRadiusPx: Float,
        val coverRotationDeg: Float,
        val hasSharedTitle: Boolean,
        val titleLeft: Float,
        val titleBaselineY: Float,
        val titleScale: Float,
        val availableTitleWidthPx: Float,
        val fullTitleAlpha: Float,
        val artistSubtitleAlpha: Float,
        val artistSuffixAlpha: Float,
        // 分层退场（纯进度/收拢函数，倒拖自动倒放）
        val reflectionAlpha: Float,
        val bottomUtilityAlpha: Float,
        val volumeAlpha: Float,
        val transportAlpha: Float,
        val progressBarAlpha: Float,
        val moreButtonAlpha: Float,
        val sideCoversReveal: Float,
        val topChromeAlpha: Float,
        val lyricsBodyAlpha: Float,
        val surfaceBlend: Float,
        val playerBackgroundAlpha: Float,
        val controlsAlpha: Float,
        val controlsScale: Float,
        val controlsOffsetX: Float,
        val controlsTopY: Float,
    )

    /** 将任意旋转角归一化到最短有符号角 (-180, 180]，避免收起/展开时封面绕远路反转。 */
    fun shortestSignedAngleDeg(angleDeg: Float): Float {
        var normalized = angleDeg % 360f
        if (normalized > 180f) normalized -= 360f
        if (normalized <= -180f) normalized += 360f
        return normalized
    }

    /** 解析阻尼谐振子求解：从 [start] 到 [target] 随时间 [timeSec] 的位移与速度。 */
    fun sampleSpring(
        start: Float,
        target: Float,
        initialVelocity: Float,
        timeSec: Float,
        params: JellySpringParams,
    ): SpringState {
        if (timeSec <= 0f) return SpringState(start, initialVelocity)
        val x0 = start - target
        val omega0 = sqrt(params.stiffness)
        val zeta = params.dampingRatio

        val displacement: Float
        val velocity: Float
        when {
            zeta < 1f -> {
                val omegaD = omega0 * sqrt(1f - zeta * zeta)
                val decay = exp(-zeta * omega0 * timeSec)
                val cosTerm = cos(omegaD * timeSec)
                val sinTerm = sin(omegaD * timeSec)
                val c1 = x0
                val c2 = (initialVelocity + zeta * omega0 * x0) / omegaD
                displacement = decay * (c1 * cosTerm + c2 * sinTerm)
                velocity = decay * (
                    (-zeta * omega0 * c1 + omegaD * c2) * cosTerm +
                        (-zeta * omega0 * c2 - omegaD * c1) * sinTerm
                    )
            }
            zeta == 1f -> {
                val decay = exp(-omega0 * timeSec)
                val c1 = x0
                val c2 = initialVelocity + omega0 * x0
                displacement = decay * (c1 + c2 * timeSec)
                velocity = decay * (c2 - omega0 * (c1 + c2 * timeSec))
            }
            else -> {
                val root = sqrt(zeta * zeta - 1f)
                val r1 = -omega0 * (zeta - root)
                val r2 = -omega0 * (zeta + root)
                val c2 = (initialVelocity - r1 * x0) / (r2 - r1)
                val c1 = x0 - c2
                val e1 = exp(r1 * timeSec)
                val e2 = exp(r2 * timeSec)
                displacement = c1 * e1 + c2 * e2
                velocity = c1 * r1 * e1 + c2 * r2 * e2
            }
        }
        return SpringState(target + displacement, velocity)
    }

    /** 真实顶边行程 D = miniTop - fullTop；无效时降级为容器高的 0.75 倍。 */
    fun computeTravelDistancePx(
        fullTopPx: Float,
        miniTopPx: Float,
        containerHeightPx: Float,
        minValidTravelPx: Float,
    ): Float {
        val raw = miniTopPx - fullTopPx
        return if (raw >= minValidTravelPx) {
            raw
        } else {
            (containerHeightPx * FALLBACK_TRAVEL_FRACTION).coerceAtLeast(1f)
        }
    }

    /** 将收起弹簧的负向过冲进度映射为平滑软封顶的纵向向下位移（在 rawProgress == 0 处保持 C1 速度连续）。 */
    fun computeCollapseOvershootYPx(
        rawProgress: Float,
        travelDistancePx: Float,
        maxOvershootPx: Float,
    ): Float {
        if (rawProgress >= 0f || travelDistancePx <= 0f || maxOvershootPx <= 0f) return 0f
        val rawDownPx = -rawProgress * travelDistancePx
        return (maxOvershootPx * tanh((rawDownPx / maxOvershootPx).toDouble())).toFloat()
    }

    /** 1:1 线性跟手公式：向下为正，触边夹紧至 [0, 1]，无橡皮筋与提前硬停。 */
    fun progressFromFingerDrag(
        startProgress: Float,
        dragDeltaYPx: Float,
        travelDistancePx: Float,
    ): Float {
        val d = travelDistancePx.coerceAtLeast(1f)
        return (startProgress - dragDeltaYPx / d).coerceIn(0f, 1f)
    }

    /** 将手指像素速度（向下为正）换算为进度空间初速度（向全屏为正），不强塞最小速度。 */
    fun velocityToProgressVelocity(
        velocityYPxPerSec: Float,
        travelDistancePx: Float,
    ): Float {
        val d = travelDistancePx.coerceAtLeast(1f)
        return (-velocityYPxPerSec / d).coerceIn(-MAX_PROGRESS_VELOCITY, MAX_PROGRESS_VELOCITY)
    }

    /** 释放终点判定：近静止按距离，否则按短时间速度投影选择 0（收起）或 1（回全屏）。 */
    fun decideReleaseTarget(
        progress: Float,
        velocityYPxPerSec: Float,
        travelDistancePx: Float,
        stationaryThresholdPxPerSec: Float,
        projectionSec: Float = RELEASE_PROJECTION_SEC,
    ): Float {
        val p = progress.coerceIn(0f, 1f)
        if (abs(velocityYPxPerSec) < stationaryThresholdPxPerSec) {
            return if (p < 0.5f) 0f else 1f
        }
        val projected = p + velocityToProgressVelocity(velocityYPxPerSec, travelDistancePx) * projectionSec
        return if (projected < 0.5f) 0f else 1f
    }

    /**
     * 基于主进度 [progress]（1=全屏，0=迷你条）、高度比驱动收拢量 d 以及局部惯性求值单帧状态。
     */
    fun evaluateMorphFrame(
        progress: Float,
        fullRect: RectBounds,
        miniRect: RectBounds,
        screenCornerRadiusPx: Float,
        miniCornerRadiusPx: Float,
        playerCoverRect: RectBounds? = null,
        miniCoverRect: RectBounds? = null,
        playerCoverRadiusPx: Float = 0f,
        miniCoverRadiusPx: Float = 0f,
        miniCoverRotationDeg: Float = 0f,
        initialPressScale: Float = 1f,
        miniCardElevationPx: Float = 0f,
        dragElevationPx: Float = miniCardElevationPx,
        miniSurfaceAlphaFraction: Float = 1f,
        playerTitleRect: RectBounds? = null,
        miniTitleRect: RectBounds? = null,
        playerTitleBaselineY: Float = 0f,
        miniTitleBaselineY: Float = 0f,
        playerTitleTextSizePx: Float = 0f,
        miniTitleTextSizePx: Float = 0f,
        playerTitleCentered: Boolean = false,
        collisionBufferPx: Float = 0f,
        coverTitleGapPx: Float = 0f,
        controlsWidthPx: Float = 0f,
        controlsRightInsetPx: Float = 0f,
        controlsTopLocalY: Float = 0f,
        controlsGapToTitlePx: Float = 0f,
        controlsSlideDistancePx: Float = 0f,
        bottomProgress: Float = progress,
        bottomTailPx: Float = 0f,
        widthBreathScale: Float = 1f,
        coverInertiaOffsetYPx: Float = 0f,
        titleInertiaOffsetYPx: Float = 0f,
        useLiveGlassBackdrop: Boolean = false,
        wideMiniPlayer: Boolean = false,
    ): MorphFrame {
        val p = progress.coerceIn(0f, 1f)
        val c = 1f - p
        val cBottom = 1f - bottomProgress.coerceIn(0f, 1f)
        val midEnvelope = sin(c * Math.PI).toFloat().coerceIn(0f, 1f)

        // 展开起步：直接从实际按压缩放抬起，避免第一帧跳回 1.0。
        val pressLiftScale = if (initialPressScale < 0.999f) {
            lerp(initialPressScale, 1f, smoothStep(range(p, 0f, 0.16f)))
        } else {
            1f
        }

        // 外框：顶边 100% 跟手，底边携滞后与快甩拖尾，宽度中段随速度轻呼吸。
        val baseLeft = lerp(fullRect.left, miniRect.left, c)
        val baseRight = lerp(fullRect.right, miniRect.right, c)
        val baseW = (baseRight - baseLeft).coerceAtLeast(1f)
        val centerX = (baseLeft + baseRight) * 0.5f
        val effectiveBreath = 1f + (widthBreathScale - 1f) * midEnvelope
        val halfW = baseW * effectiveBreath * 0.5f
        val cardTop = lerp(fullRect.top, miniRect.top, c)
        val rawBottom = lerp(fullRect.bottom, miniRect.bottom, cBottom) + bottomTailPx.coerceAtLeast(0f)
        val cardBottom = rawBottom.coerceAtLeast(cardTop + miniRect.height)
        val cardBounds = RectBounds(
            left = centerX - halfW,
            top = cardTop,
            right = centerX + halfW,
            bottom = cardBottom,
        )

        // 高度比驱动自适应单行收拢系数 d：3.6h → 1.4h 内排成单行，低于 1.4h 锁定单行只收底边。
        val miniH = miniRect.height.coerceAtLeast(1f)
        val maxR = (fullRect.height / miniH).coerceAtLeast(1.1f)
        val upperR = minOf(3.6f, maxR * 0.65f).coerceAtLeast(2.0f)
        val lowerR = minOf(1.4f, upperR - 0.4f).coerceAtLeast(1.1f)
        val heightRatio = cardBounds.height / miniH
        val d = 1f - smoothStep(range(heightRatio, lowerR, upperR))

        // 四角圆角：0..0.14 显现至屏幕圆角，后续平滑收拢至迷你条圆角。
        val cardCornerRadiusPx = when {
            c <= 0.001f -> 0f
            c < 0.14f -> smoothStep(range(c, 0f, 0.14f)) * screenCornerRadiusPx
            else -> lerp(screenCornerRadiusPx, miniCornerRadiusPx, range(c, 0.14f, 1f))
        }.coerceAtLeast(0f)

        // 阴影连续收敛到真实迷你条阴影，交接瞬间零跳变。
        val peakDragElevation = maxOf(miniCardElevationPx, dragElevationPx)
        val activeElevation = peakDragElevation * smoothStep(range(c, 0.04f, 0.18f))
        val cardElevationPx = lerp(activeElevation, miniCardElevationPx, d)

        // 黑胶外圈随单行收拢浮现，不参与封面旋转。
        val vinylRingAlpha = smoothStep(range(d, 0.45f, 0.96f))

        // 封面：屏幕插值与锚定 cardTop 的单行位置平滑过渡，末段仅旋转内部图片至真实静止角。
        val hasSharedCover = playerCoverRect != null && miniCoverRect != null &&
            playerCoverRect.width > 1f && miniCoverRect.width > 1f
        val coverScale: Float
        val coverBounds: RectBounds?
        val coverCornerRadiusPx: Float
        val coverRotationDeg: Float
        if (hasSharedCover) {
            val endScale = (miniCoverRect.width / playerCoverRect.width).coerceIn(0.05f, 1.5f)
            val screenScale = lerp(1f, endScale, c)
            coverScale = lerp(screenScale, endScale, d)
            val cw = playerCoverRect.width * coverScale
            val ch = playerCoverRect.height * coverScale

            val screenLeft = lerp(playerCoverRect.left, miniCoverRect.left, c)
            val screenTop = lerp(playerCoverRect.top, miniCoverRect.top, c)
            val rowCoverLeft = cardBounds.left + (miniCoverRect.left - miniRect.left)
            val rowCoverTop = cardBounds.top + (miniCoverRect.top - miniRect.top)
            val cx = lerp(screenLeft, rowCoverLeft, d)
            val cy = lerp(screenTop, rowCoverTop, d) + coverInertiaOffsetYPx * midEnvelope
            coverBounds = RectBounds(cx, cy, cx + cw, cy + ch)
            if (wideMiniPlayer) {
                val playerRadiusRatio = playerCoverRadiusPx / minOf(playerCoverRect.width, playerCoverRect.height)
                val miniRadiusRatio = miniCoverRadiusPx / minOf(miniCoverRect.width, miniCoverRect.height)
                coverCornerRadiusPx = lerp(playerRadiusRatio, miniRadiusRatio, maxOf(c, d)) * minOf(cw, ch)
            } else {
                val screenRadius = lerp(playerCoverRadiusPx, miniCoverRadiusPx, c)
                coverCornerRadiusPx = lerp(screenRadius, miniCoverRadiusPx, d).coerceAtLeast(0f)
            }
            coverRotationDeg = shortestSignedAngleDeg(miniCoverRotationDeg) * smoothStep(range(d, 0.40f, 1f))
        } else {
            coverScale = 1f
            coverBounds = null
            coverCornerRadiusPx = 0f
            coverRotationDeg = 0f
        }

        // 右侧迷你按钮锚定 cardTop，随 d 滑入并保持 1:1 静止比例。
        val controlsAlpha = if (wideMiniPlayer) {
            smoothStep(range(d, 0.12f, 0.92f))
        } else {
            smoothStep(range(d, 0.38f, 0.90f))
        }
        val controlsMotion = if (wideMiniPlayer) 1f else smoothStep(range(d, 0.38f, 0.94f))
        val controlsScale = lerp(0.88f, 1f, controlsMotion)
        val controlsOffsetX = (1f - controlsMotion) * controlsSlideDistancePx
        val controlsTopY = cardBounds.top + controlsTopLocalY

        // 单一主歌名全程可见（fullTitleAlpha=1f），严格避让封面与右侧按钮。
        val hasSharedTitle = playerTitleRect != null && miniTitleRect != null &&
            playerTitleTextSizePx > 1f && miniTitleTextSizePx > 1f
        val titleScale: Float
        val titleBaselineY: Float
        val titleLeft: Float
        val availableTitleWidthPx: Float
        val artistSubtitleAlpha: Float
        val artistSuffixAlpha: Float
        if (hasSharedTitle) {
            val endScale = (miniTitleTextSizePx / playerTitleTextSizePx).coerceIn(0.55f, 1.2f)
            val screenScale = lerp(1f, endScale, c)
            titleScale = lerp(screenScale, endScale, d)

            val screenBaseY = lerp(playerTitleBaselineY, miniTitleBaselineY, c)
            val rowBaseY = cardBounds.top + (miniTitleBaselineY - miniRect.top)
            titleBaselineY = lerp(screenBaseY, rowBaseY, d) + titleInertiaOffsetYPx * midEnvelope

            val startLeft = if (playerTitleCentered) {
                playerTitleRect.centerX - playerTitleRect.width * 0.5f
            } else {
                playerTitleRect.left
            }
            val screenLeft = lerp(startLeft, miniTitleRect.left, c)
            val rowTitleLeft = cardBounds.left + (miniTitleRect.left - miniRect.left)
            val rawLeft = lerp(screenLeft, rowTitleLeft, d)
            titleLeft = if (coverBounds != null && d < 0.999f) {
                val estTitleTop = titleBaselineY - playerTitleTextSizePx * titleScale * 0.92f
                val verticalGap = estTitleTop - coverBounds.bottom
                val proximityAvoid = if (collisionBufferPx > 0f) {
                    smoothStep(range(collisionBufferPx - verticalGap, 0f, collisionBufferPx))
                } else {
                    if (verticalGap < 0f) 1f else 0f
                }
                val avoidWeight = maxOf(proximityAvoid, smoothStep(range(d, 0.20f, 0.72f)))
                val safeLeft = coverBounds.right + coverTitleGapPx
                maxOf(rawLeft, lerp(rawLeft, safeLeft, avoidWeight))
            } else {
                rawLeft
            }

            // 计算标题安全宽度：右侧控件进场后绝不允许歌手后缀侵入播放按钮热区。
            val fullRightLimit = cardBounds.right - maxOf(controlsRightInsetPx, 0f)
            val controlsLeftEdge = cardBounds.right - controlsRightInsetPx - controlsWidthPx * controlsScale
            val dockedRightLimit = if (controlsWidthPx > 0f) {
                controlsLeftEdge - controlsGapToTitlePx
            } else {
                fullRightLimit
            }
            val rightLimit = lerp(fullRightLimit, dockedRightLimit, smoothStep(range(d, 0.22f, 0.62f)))
            availableTitleWidthPx = (rightLimit - titleLeft).coerceAtLeast(1f)

            val expandedArtistAlpha = 1f - smoothStep(range(c, 0.36f, 0.66f))
            artistSubtitleAlpha = if (wideMiniPlayer) maxOf(expandedArtistAlpha, controlsAlpha) else expandedArtistAlpha
            artistSuffixAlpha = if (wideMiniPlayer) 0f else smoothStep(range(d, 0.48f, 0.94f))
        } else {
            titleScale = 1f
            titleBaselineY = 0f
            titleLeft = 0f
            availableTitleWidthPx = 0f
            artistSubtitleAlpha = 1f
            artistSuffixAlpha = 0f
        }

        // 单一连续表面混合：由 d 驱动，实时玻璃模式下背景平滑淡出至 0 以露出下层真玻璃。
        val surfaceBlend = smoothStep(range(d, 0.12f, 0.92f))
        val playerBackgroundAlpha = when {
            useLiveGlassBackdrop -> 1f - surfaceBlend
            miniSurfaceAlphaFraction < 0.99f ->
                1f - smoothStep(range(d, 0.80f, 1.0f)) * (1f - miniSurfaceAlphaFraction.coerceIn(0f, 1f))
            else -> 1f
        }

        // 分层退场曲线（大封面与歌词主体保持紧凑退场，不与单行标题穿插）。
        val reflectionAlpha = 1f - smoothStep(range(c, 0.06f, 0.30f))
        val bottomUtilityAlpha = 1f - smoothStep(range(c, 0.08f, 0.24f))
        val volumeAlpha = 1f - smoothStep(range(c, 0.12f, 0.28f))
        val transportAlpha = 1f - smoothStep(range(c, 0.16f, 0.34f))
        val progressBarAlpha = 1f - smoothStep(range(c, 0.20f, 0.38f))
        val moreButtonAlpha = 1f - smoothStep(range(c, 0.15f, 0.42f))
        val sideCoversReveal = 1f - smoothStep(range(c, 0.30f, 0.65f))
        val topChromeAlpha = 1f - smoothStep(range(c, 0.30f, 0.65f))
        val lyricsBodyAlpha = 1f - smoothStep(range(c, 0.08f, 0.42f))

        return MorphFrame(
            progress = p,
            collapseAmount = c,
            heightRatio = heightRatio,
            dockProgress = d,
            cardBounds = cardBounds,
            cardCornerRadiusPx = cardCornerRadiusPx,
            cardElevationPx = cardElevationPx,
            pressLiftScale = pressLiftScale,
            vinylRingAlpha = vinylRingAlpha,
            hasSharedCover = hasSharedCover,
            coverBounds = coverBounds,
            coverScale = coverScale,
            coverCornerRadiusPx = coverCornerRadiusPx,
            coverRotationDeg = coverRotationDeg,
            hasSharedTitle = hasSharedTitle,
            titleLeft = titleLeft,
            titleBaselineY = titleBaselineY,
            titleScale = titleScale,
            availableTitleWidthPx = availableTitleWidthPx,
            fullTitleAlpha = 1f,
            artistSubtitleAlpha = artistSubtitleAlpha,
            artistSuffixAlpha = artistSuffixAlpha,
            reflectionAlpha = reflectionAlpha,
            bottomUtilityAlpha = bottomUtilityAlpha,
            volumeAlpha = volumeAlpha,
            transportAlpha = transportAlpha,
            progressBarAlpha = progressBarAlpha,
            moreButtonAlpha = moreButtonAlpha,
            sideCoversReveal = sideCoversReveal,
            topChromeAlpha = topChromeAlpha,
            lyricsBodyAlpha = lyricsBodyAlpha,
            surfaceBlend = surfaceBlend,
            playerBackgroundAlpha = playerBackgroundAlpha,
            controlsAlpha = controlsAlpha,
            controlsScale = controlsScale,
            controlsOffsetX = controlsOffsetX,
            controlsTopY = controlsTopY,
        )
    }

    private fun range(value: Float, start: Float, end: Float): Float {
        if (end <= start) return if (value >= end) 1f else 0f
        return ((value - start) / (end - start)).coerceIn(0f, 1f)
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private fun smoothStep(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }
}

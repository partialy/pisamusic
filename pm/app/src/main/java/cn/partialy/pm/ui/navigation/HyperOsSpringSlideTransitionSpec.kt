package cn.partialy.pm.ui.navigation

import android.graphics.Outline
import android.os.Build
import android.view.RoundedCorner
import android.view.View
import android.view.ViewOutlineProvider
import cn.partialy.pm.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 复刻 HyperOS 系统级 Activity 横向推入/退出物理弹簧转场：
 * - 进退场完全对称，采用线性时间轴驱动二阶欠阻尼弹簧（ζ=0.95, response=0.405s, 总时长 500ms）；
 * - 前景页与背景页严格 4:1 视差联动，背景叠加最大 50% 纯黑遮罩，零缩放、零边缘阴影；
 * - 前景页全程保持屏幕物理同款大圆角裁剪，动画结束后精准恢复原有 Outline 配置。
 */
object HyperOsSpringSlideTransitionSpec : PmFragmentTransitionSpec {

    override val enterDurationMs: Long = 500L
    override val exitDurationMs: Long = 500L
    override val useLinearTime: Boolean = true

    private const val SPRING_DAMPING_RATIO = 0.95
    private const val SPRING_RESPONSE_SEC = 0.405
    private const val TOTAL_DURATION_SEC = 0.50
    private const val BACK_PARALLAX_RATIO = 0.25f
    internal const val MAX_SCRIM_ALPHA = 0.50f
    private const val FALLBACK_CORNER_WIDTH_RATIO = 0.112f

    private val omegaN = 2.0 * PI / SPRING_RESPONSE_SEC
    private val omegaD = omegaN * sqrt(1.0 - SPRING_DAMPING_RATIO * SPRING_DAMPING_RATIO)
    private val springEndValue = rawSpring(TOTAL_DURATION_SEC)

    private data class SavedOutlineState(
        val provider: ViewOutlineProvider?,
        val clipToOutline: Boolean,
    )

    private fun rawSpring(timeSec: Double): Double {
        if (timeSec <= 0.0) return 0.0
        val decay = exp(-SPRING_DAMPING_RATIO * omegaN * timeSec)
        return 1.0 - decay * (
            cos(omegaD * timeSec) +
                (SPRING_DAMPING_RATIO * omegaN / omegaD) * sin(omegaD * timeSec)
            )
    }

    /** 将线性归一化时间 [rawFraction] (0..1) 映射为端点归一化的物理弹簧位移进度 (0..1)。 */
    internal fun evaluateSpringProgress(rawFraction: Float): Float {
        if (rawFraction <= 0f) return 0f
        if (rawFraction >= 1f) return 1f
        val value = rawSpring(rawFraction.toDouble() * TOTAL_DURATION_SEC) / springEndValue
        return value.toFloat().coerceIn(0f, 1f)
    }

    /** 计算统一前景留在屏内的进度 `eased ∈ [0f, 1f]`，退场时严格对称反演。 */
    internal fun resolveEasedProgress(rawProgress: Float, isPush: Boolean): Float {
        val raw = rawProgress.coerceIn(0f, 1f)
        return if (isPush) {
            evaluateSpringProgress(raw)
        } else {
            1f - evaluateSpringProgress(1f - raw)
        }
    }

    override fun resolveChromeProgress(rawProgress: Float, isPush: Boolean): Float =
        resolveEasedProgress(rawProgress, isPush)

    override fun resolveScrimAlpha(rawProgress: Float, isPush: Boolean): Float =
        resolveScrimAlphaForEased(resolveEasedProgress(rawProgress, isPush))

    internal fun resolveScrimAlphaForEased(easedProgress: Float): Float =
        MAX_SCRIM_ALPHA * easedProgress.coerceIn(0f, 1f)

    override fun applyFrame(
        frontView: View,
        backView: View?,
        progress: Float,
        isPush: Boolean,
        containerWidthPx: Int,
    ) {
        val eased = resolveEasedProgress(progress, isPush)
        applyEasedFrame(frontView, backView, eased, containerWidthPx, clipRoundedCorners = true)
    }

    /** 抽屉容器内子页切换时禁用屏幕大圆角裁剪，避免右边缘出现圆角伪影。 */
    internal fun applyFrameWithoutRoundedCorners(
        frontView: View,
        backView: View?,
        progress: Float,
        isPush: Boolean,
        containerWidthPx: Int,
    ) {
        val eased = resolveEasedProgress(progress, isPush)
        applyEasedFrame(frontView, backView, eased, containerWidthPx, clipRoundedCorners = false)
    }

    internal fun applyEasedFrame(
        frontView: View,
        backView: View?,
        easedProgress: Float,
        containerWidthPx: Int,
        clipRoundedCorners: Boolean = true,
    ) {
        if (clipRoundedCorners) {
            ensureRoundedCornerOutline(frontView, containerWidthPx)
        }
        val eased = easedProgress.coerceIn(0f, 1f)
        val width = containerWidthPx.toFloat().coerceAtLeast(1f)

        frontView.translationX = width * (1f - eased)
        frontView.translationY = 0f
        frontView.scaleX = 1f
        frontView.scaleY = 1f
        frontView.alpha = 1f

        backView?.let {
            it.translationX = -width * BACK_PARALLAX_RATIO * eased
            it.translationY = 0f
            it.scaleX = 1f
            it.scaleY = 1f
        }
    }

    override fun resetView(view: View) {
        view.translationX = 0f
        view.translationY = 0f
        view.scaleX = 1f
        view.scaleY = 1f
        view.alpha = 1f

        val saved = view.getTag(R.id.secondaryTransitionSavedOutline) as? SavedOutlineState
        if (saved != null) {
            view.setTag(R.id.secondaryTransitionSavedOutline, null)
            view.outlineProvider = saved.provider
            view.clipToOutline = saved.clipToOutline
        }
    }

    private fun ensureRoundedCornerOutline(view: View, containerWidthPx: Int) {
        if (view.getTag(R.id.secondaryTransitionSavedOutline) != null) return
        val saved = SavedOutlineState(
            provider = view.outlineProvider,
            clipToOutline = view.clipToOutline,
        )
        view.setTag(R.id.secondaryTransitionSavedOutline, saved)
        val radiusPx = resolveScreenCornerRadiusPx(view, containerWidthPx)
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(target: View, outline: Outline) {
                outline.setRoundRect(0, 0, target.width, target.height, radiusPx)
            }
        }
        view.clipToOutline = true
    }

    private fun resolveScreenCornerRadiusPx(view: View, containerWidthPx: Int): Float {
        val density = view.resources.displayMetrics.density
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val insets = view.rootWindowInsets
            val topRadius = insets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0
            val cornerRadius = if (topRadius > 0) {
                topRadius
            } else {
                insets?.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)?.radius ?: 0
            }
            if (cornerRadius > 0) {
                return cornerRadius.toFloat().coerceAtMost(56f * density)
            }
        }
        return (containerWidthPx * FALLBACK_CORNER_WIDTH_RATIO).coerceIn(28f * density, 52f * density)
    }
}

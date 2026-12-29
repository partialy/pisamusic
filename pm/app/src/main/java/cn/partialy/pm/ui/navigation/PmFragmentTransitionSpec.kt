package cn.partialy.pm.ui.navigation

import android.view.View
import android.view.animation.PathInterpolator

/**
 * 二级 Fragment 导航转场动画规范（全站后续统一动效的唯一可插拔接口）。
 *
 * 约定：
 * - [progress] 始终处于 `0f..1f`：`0f` 表示完全显示底层页（push 起点 / pop 终点），
 *   `1f` 表示完全显示顶层页（push 终点 / pop 起点）。
 * - 动画结束或取消后，宿主会调用 [resetView] 归零视图属性，避免残留变换。
 */
interface PmFragmentTransitionSpec {
    val enterDurationMs: Long
    val exitDurationMs: Long
    val useLinearTime: Boolean get() = false

    fun resolveChromeProgress(rawProgress: Float, isPush: Boolean): Float = rawProgress

    fun resolveScrimAlpha(rawProgress: Float, isPush: Boolean): Float = 0f

    fun applyFrame(
        frontView: View,
        backView: View?,
        progress: Float,
        isPush: Boolean,
        containerWidthPx: Int,
    )

    fun resetView(view: View)
}

/**
 * 默认简洁侧滑转场实现（第一批过渡占位，后续可直接在 [PmFragmentTransitions] 统一替换）。
 */
object DefaultSlideFragmentTransitionSpec : PmFragmentTransitionSpec {
    override val enterDurationMs: Long = 320L
    override val exitDurationMs: Long = 280L

    private val interpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private const val BACK_PARALLAX_RATIO = 0.22f

    override fun applyFrame(
        frontView: View,
        backView: View?,
        progress: Float,
        isPush: Boolean,
        containerWidthPx: Int,
    ) {
        val raw = progress.coerceIn(0f, 1f)
        val eased = if (isPush) interpolator.getInterpolation(raw) else 1f - interpolator.getInterpolation(1f - raw)
        val width = containerWidthPx.toFloat().coerceAtLeast(1f)
        frontView.translationX = width * (1f - eased)
        backView?.translationX = -width * BACK_PARALLAX_RATIO * eased
    }

    override fun resetView(view: View) {
        view.translationX = 0f
        view.translationY = 0f
        view.scaleX = 1f
        view.scaleY = 1f
        view.alpha = 1f
    }
}

/**
 * 全站二级 Fragment 转场动画注册中心。
 * 后续统一调整动画时，只需替换 [defaultSpec] 或按 `routeTag` 调用 [register]。
 */
object PmFragmentTransitions {
    @Volatile
    var defaultSpec: PmFragmentTransitionSpec = DefaultSlideFragmentTransitionSpec

    private val routeSpecs = mutableMapOf<String, PmFragmentTransitionSpec>()

    @Synchronized
    fun register(routeTag: String, spec: PmFragmentTransitionSpec) {
        routeSpecs[routeTag] = spec
    }

    @Synchronized
    fun unregister(routeTag: String) {
        routeSpecs.remove(routeTag)
    }

    @Synchronized
    fun clearOverrides() {
        routeSpecs.clear()
    }

    @Synchronized
    fun resolve(
        routeTag: String,
        overrideSpec: PmFragmentTransitionSpec? = null,
    ): PmFragmentTransitionSpec = overrideSpec ?: routeSpecs[routeTag] ?: defaultSpec
}

package cn.partialy.pm.ui.player.theme.render

import android.content.Context
import android.graphics.Canvas
import cn.partialy.pm.ui.player.theme.engine.ThemePlaybackEvent
import cn.partialy.pm.ui.player.theme.engine.ThemeRenderState
import cn.partialy.pm.ui.player.theme.model.ResolvedThemePlan

/**
 * 渲染器附着上下文：提供主题方案、像素密度与共享有界缓存，不暴露任何播放控制接口。
 */
data class RendererAttachContext(
    val context: Context?,
    val density: Float,
    val plan: ResolvedThemePlan,
    val resourceCache: RenderResourceCache,
)

/**
 * 主题通用渲染器基接口（背景 / 粒子 / 进度 / 前景共用统一生命周期契约）。
 */
interface ThemeRenderer {
    val rendererId: String

    fun onAttach(context: RendererAttachContext) {}

    fun onResize(width: Int, height: Int) {}

    fun onEvent(event: ThemePlaybackEvent) {}

    fun update(state: ThemeRenderState) {}

    fun draw(canvas: Canvas, state: ThemeRenderState)

    fun release() {}
}

/**
 * 底层背景画布渲染器（置于 bgScrim 之下）。
 */
interface BackgroundRenderer : ThemeRenderer

/**
 * 全屏氛围粒子画布渲染器（置于背景之上、bgScrim 之下）。
 */
interface EffectRenderer : ThemeRenderer

/**
 * 前景轻特效渲染器（置于 contentLayout 之上，仅绘碎冰/封面积雪等非交互效果）。
 */
interface ForegroundRenderer : ThemeRenderer

/**
 * 进度条轨道几何描述（与原生 AppCompatSeekBar padding / thumbOffset / RTL 严格一致）。
 */
data class SeekBarTrackGeometry(
    val width: Int,
    val height: Int,
    val trackLeft: Float,
    val trackRight: Float,
    val trackCenterY: Float,
    val thumbX: Float,
    val isRtl: Boolean,
) {
    val trackWidth: Float
        get() = (trackRight - trackLeft).coerceAtLeast(0f)

    fun fractionToX(fraction: Float): Float {
        val clamped = fraction.coerceIn(0f, 1f)
        return if (isRtl) {
            trackRight - trackWidth * clamped
        } else {
            trackLeft + trackWidth * clamped
        }
    }

    companion object {
        fun compute(
            width: Int,
            height: Int,
            paddingLeft: Int,
            paddingRight: Int,
            paddingTop: Int,
            paddingBottom: Int,
            progressFraction: Float,
            isRtl: Boolean,
        ): SeekBarTrackGeometry {
            val left = paddingLeft.toFloat().coerceIn(0f, width.toFloat())
            val right = (width - paddingRight).toFloat().coerceIn(left, width.toFloat())
            val contentTop = paddingTop.toFloat()
            val contentBottom = (height - paddingBottom).toFloat().coerceAtLeast(contentTop)
            val centerY = (contentTop + contentBottom) * 0.5f
            val clamped = progressFraction.coerceIn(0f, 1f)
            val thumbX = if (isRtl) {
                right - (right - left) * clamped
            } else {
                left + (right - left) * clamped
            }
            return SeekBarTrackGeometry(
                width = width,
                height = height,
                trackLeft = left,
                trackRight = right,
                trackCenterY = centerY,
                thumbX = thumbX,
                isRtl = isRtl,
            )
        }
    }
}

/**
 * 自定义进度条渲染器（仅 Refreshed 模式生效；Classic 走原生 SeekBar.onDraw）。
 */
interface ProgressRenderer : ThemeRenderer {
    fun drawProgress(
        canvas: Canvas,
        geometry: SeekBarTrackGeometry,
        state: ThemeRenderState,
    )

    override fun draw(canvas: Canvas, state: ThemeRenderState) {
        // 默认通过 drawProgress 绘制，保留基类方法空实现避免误用。
    }
}

/**
 * 空渲染器（用于阶段 B 热切骨架验证、关闭粒子或未知 rendererId 安全降级）。
 */
object NoOpBackgroundRenderer : BackgroundRenderer {
    override val rendererId: String = "noop-background"
    override fun draw(canvas: Canvas, state: ThemeRenderState) = Unit
}

object NoOpEffectRenderer : EffectRenderer {
    override val rendererId: String = "noop-effect"
    override fun draw(canvas: Canvas, state: ThemeRenderState) = Unit
}

object NoOpForegroundRenderer : ForegroundRenderer {
    override val rendererId: String = "noop-foreground"
    override fun draw(canvas: Canvas, state: ThemeRenderState) = Unit
}

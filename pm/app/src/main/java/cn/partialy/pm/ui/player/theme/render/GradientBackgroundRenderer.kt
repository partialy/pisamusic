package cn.partialy.pm.ui.player.theme.render

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import cn.partialy.pm.ui.player.theme.engine.ThemeRenderState
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.widget.PlayerButtonStylePolicy

/**
 * 声明式渐变/纯色背景渲染器（供内置或 Admin 下发渐变色表主题使用）。
 */
class GradientBackgroundRenderer(
    private val rawColors: List<String> = emptyList(),
) : BackgroundRenderer {
    override val rendererId: String = ThemeIds.BG_GRADIENT

    private var width: Int = 0
    private var height: Int = 0
    private var parsedColors: IntArray = DEFAULT_COLORS
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onAttach(context: RendererAttachContext) {
        val fromSpec = if (rawColors.isNotEmpty()) rawColors else context.plan.background.colors
        val resolved = fromSpec.map { PlayerButtonStylePolicy.parseColorOrDefault(it, Color.BLACK) }
        parsedColors = when {
            resolved.isEmpty() -> DEFAULT_COLORS
            resolved.size == 1 -> intArrayOf(resolved.first(), resolved.first())
            else -> resolved.toIntArray()
        }
        rebuildShader()
    }

    override fun onResize(width: Int, height: Int) {
        this.width = width
        this.height = height
        rebuildShader()
    }

    override fun draw(canvas: Canvas, state: ThemeRenderState) {
        if (width <= 0 || height <= 0) return
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    }

    private fun rebuildShader() {
        if (width <= 0 || height <= 0) return
        paint.shader = LinearGradient(
            0f,
            0f,
            width * 0.25f,
            height.toFloat(),
            parsedColors,
            null,
            Shader.TileMode.CLAMP,
        )
    }

    companion object {
        private val DEFAULT_COLORS = intArrayOf(
            0xFF0E172A.toInt(),
            0xFF1E293B.toInt(),
            0xFF090D16.toInt(),
        )
    }
}

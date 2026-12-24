package cn.partialy.pm.ui.player.cdswitcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Outline
import android.util.AttributeSet
import android.view.View
import android.view.ViewOutlineProvider
import cn.partialy.pm.ui.player.CompactDiscRenderer

/**
 * 切歌抛飞阶段使用的独立圆形 CD 视图（挂载于播放页根覆盖层，永不被卡片边界裁切）。
 * 直接复用 [CompactDiscRenderer] 并保持 0° 正向渲染。
 */
internal class ClassicCoverFlyingDiscView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val renderer = CompactDiscRenderer(resources.displayMetrics.density)

    init {
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setOval(0, 0, view.width, view.height)
            }
        }
    }

    fun bindArtwork(bitmap: Bitmap?, tint: Int?) {
        renderer.setArtwork(bitmap)
        renderer.setSurfaceTint(tint)
        invalidate()
    }

    fun clearArtwork() {
        renderer.setArtwork(null)
        renderer.setSurfaceTint(null)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        renderer.setSize(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        renderer.draw(canvas, 0f)
    }
}

package cn.partialy.pm.ui.player.cdswitcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Region
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.view.ViewOutlineProvider
import cn.partialy.pm.ui.player.CompactDiscRenderer

/**
 * 切歌抛飞阶段使用的独立圆形 CD 视图（挂载于播放页根覆盖层，永不被卡片边界裁切）。
 * 直接复用 [CompactDiscRenderer] 并保持 0° 正向渲染；
 * 飞行靠近封面时通过实时抠除 [occluderView] 圆角轮廓，实现 CD 从底边被封面精准「吞入」背后的遮挡效果。
 */
internal class ClassicCoverFlyingDiscView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val renderer = CompactDiscRenderer(density)
    private val occluderPath = Path()
    private val occluderRect = RectF()
    private val selfLoc = IntArray(2)
    private val occluderLoc = IntArray(2)

    private var occluderView: View? = null
    private var occluderCornerRadiusPx: Float = 12f * density

    init {
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setOval(0, 0, view.width, view.height)
            }
        }
    }

    fun setDiscStyle(style: CompactDiscRenderer.DiscStyle) {
        renderer.setStyle(style)
        invalidate()
    }

    fun bindArtwork(bitmap: Bitmap?, tint: Int?) {
        renderer.setArtwork(bitmap)
        renderer.setSurfaceTint(tint)
        invalidate()
    }

    /** 绑定需要遮挡在 CD 前方的封面视图，飞行经过封面区域时自动抠除封面矩形形成「从底边吞入」效果。 */
    fun setOccluder(view: View?, cornerRadiusDp: Float = 12f) {
        occluderView = view
        occluderCornerRadiusPx = cornerRadiusDp * density
        invalidate()
    }

    fun clearArtwork() {
        occluderView = null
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
        val occluder = occluderView
        if (occluder != null && occluder.isShown && occluder.width > 0 && occluder.height > 0) {
            getLocationInWindow(selfLoc)
            occluder.getLocationInWindow(occluderLoc)

            val invSx = if (scaleX > 0.001f) 1f / scaleX else 1f
            val invSy = if (scaleY > 0.001f) 1f / scaleY else 1f

            val left = (occluderLoc[0] - selfLoc[0]) * invSx
            val top = (occluderLoc[1] - selfLoc[1]) * invSy
            val right = left + (occluder.width * occluder.scaleX) * invSx
            val bottom = top + (occluder.height * occluder.scaleY) * invSy
            val cornerR = occluderCornerRadiusPx * occluder.scaleX * invSx

            occluderRect.set(left, top, right, bottom)
            occluderPath.reset()
            occluderPath.addRoundRect(occluderRect, cornerR, cornerR, Path.Direction.CW)

            val checkpoint = canvas.save()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                canvas.clipOutPath(occluderPath)
            } else {
                @Suppress("DEPRECATION")
                canvas.clipPath(occluderPath, Region.Op.DIFFERENCE)
            }
            renderer.draw(canvas, 0f)
            canvas.restoreToCount(checkpoint)
            return
        }
        renderer.draw(canvas, 0f)
    }
}

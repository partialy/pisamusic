package cn.partialy.pm.ui.player.theme.cover

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import cn.partialy.pm.ui.player.CompactDiscRenderer

/** 复用经典 CD 的孔径与黑色透明内圈；调用方在独立图层内绘制碟盘及其投影。 */
internal class VinylCenterHoleRenderer {
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = CompactDiscRenderer.CENTER_RING_COLOR
    }
    private val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }

    fun draw(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        canvas.drawCircle(cx, cy, radius * CompactDiscRenderer.CENTER_RING_RADIUS, ringPaint)
        // 挖穿碟盘、封面及投影，而非使用固定背景色模拟孔。
        canvas.drawCircle(cx, cy, radius * CompactDiscRenderer.CENTER_HOLE_RADIUS, clearPaint)
    }
}
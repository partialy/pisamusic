package cn.partialy.pm.ui.roam.turntable

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import cn.partialy.pm.ui.roam.skin.TurntableAnchorSpec
import cn.partialy.pm.ui.roam.skin.TurntableSkinSpec

/**
 * L4 石英锁微灯 + L5 S 型唱臂、配重块、联动抬臂拨杆与动态投影。
 */
internal class TurntableTonearmRenderer {

    private val armPath = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    init {
        // 基于 344x292 逻辑坐标预建 S 型唱臂路径，杜绝 onDraw 重复分配
        armPath.moveTo(0f, -26f)
        armPath.lineTo(0f, 68f)
        armPath.cubicTo(0f, 108f, -14f, 134f, -44f, 162f)
    }

    fun draw(
        canvas: Canvas,
        width: Float,
        height: Float,
        skin: TurntableSkinSpec,
        coverAccent: Int,
        armAngleDeg: Float,
        liftProgress: Float, // 0 = 落针, 1 = 抬针/停靠
        strobePower: Float,
    ) {
        val sx = width / TurntableAnchorSpec.LOGICAL_WIDTH
        val sy = height / TurntableAnchorSpec.LOGICAL_HEIGHT
        val save = canvas.save()
        canvas.scale(sx, sy)

        val pal = skin.palette

        // L4：石英锁微灯
        drawQuartzLed(canvas, pal.quartzLedColor, strobePower)

        // L5：联动抬臂拨杆
        val cueSave = canvas.save()
        canvas.translate(267f, 81f)
        canvas.rotate(-20f - 28f * liftProgress)
        paint.color = pal.armHighlightColor
        canvas.drawRoundRect(-11f, -1.2f, 2f, 2.0f, 1.5f, 1.5f, paint)
        canvas.restoreToCount(cueSave)

        // L5：S 型唱臂（抬针时阴影偏移增大、柔度上升）
        val armSave = canvas.save()
        canvas.translate(286f, 66f)
        canvas.rotate(armAngleDeg)

        val shadowShiftX = 3.5f + 5.5f * liftProgress
        val shadowShiftY = 4.5f + 6.5f * liftProgress
        val shSave = canvas.save()
        canvas.translate(shadowShiftX, shadowShiftY)
        shadowPaint.color = Color.argb((122 - 36 * liftProgress).toInt().coerceIn(45, 130), 0, 0, 0)
        shadowPaint.strokeWidth = 7.4f + 1.4f * liftProgress
        canvas.drawPath(armPath, shadowPaint)
        canvas.restoreToCount(shSave)

        // 配重块 + 针压刻度环
        paint.style = Paint.Style.FILL
        paint.color = pal.counterweightAccent
        canvas.drawRoundRect(-8.5f, -34f, 8.5f, -15f, 3.5f, 3.5f, paint)
        paint.color = Color.argb(145, 15, 20, 30)
        canvas.drawRect(-8.5f, -20.5f, 8.5f, -18.2f, paint)

        // 双层金属臂管
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeWidth = 6.2f
        paint.color = pal.armBaseColor
        canvas.drawPath(armPath, paint)
        paint.strokeWidth = 2.6f
        paint.color = pal.armHighlightColor
        canvas.drawPath(armPath, paint)
        paint.style = Paint.Style.FILL

        // 双螺钉唱头 + 落针微光
        val headSave = canvas.save()
        canvas.translate(-44f, 162f)
        canvas.rotate(43.5f)
        paint.color = Color.parseColor("#262D3D")
        canvas.drawRoundRect(-6.5f, -5f, 6.5f, 19f, 3f, 3f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 0.8f
        paint.color = Color.argb(78, 255, 255, 255)
        canvas.drawRoundRect(-6.5f, -5f, 6.5f, 19f, 3f, 3f, paint)
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(200, 226, 232, 240)
        canvas.drawCircle(-2.5f, 4f, 1.1f, paint)
        canvas.drawCircle(2.5f, 4f, 1.1f, paint)
        if (liftProgress < 0.2f && strobePower > 0.2f) {
            paint.shader = RadialGradient(
                0f, 17f, 7f,
                intArrayOf(Color.argb((115 * strobePower).toInt(), 255, 255, 255), Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(0f, 17f, 7f, paint)
            paint.shader = null
        }
        canvas.restoreToCount(headSave)

        // 唱臂顶帽
        paint.shader = RadialGradient(
            -3f, -3f, 12f,
            intArrayOf(Color.WHITE, pal.armHighlightColor, pal.armBaseColor),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(0f, 0f, 11.2f, paint)
        paint.shader = null
        paint.color = Color.argb(120, 0, 0, 0)
        canvas.drawCircle(0f, 0f, 3.2f, paint)

        canvas.restoreToCount(armSave)
        canvas.restoreToCount(save)
    }

    private fun drawQuartzLed(canvas: Canvas, ledColor: Int, power: Float) {
        val x = 274f
        val y = 208f
        val p = 0.38f + 0.62f * power.coerceIn(0f, 1f)
        paint.shader = RadialGradient(
            x, y, 6.5f,
            intArrayOf(
                Color.argb((170 * p).toInt().coerceIn(0, 255), Color.red(ledColor), Color.green(ledColor), Color.blue(ledColor)),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(x, y, 6.5f, paint)
        paint.shader = null
        paint.color = ledColor
        canvas.drawCircle(x, y, 2.0f, paint)
    }

    companion object {
        const val REST_ANGLE_DEG = -10f
        const val PLAY_ANGLE_DEG = 16f
        const val ARM_TRANSITION_DURATION_SEC = 0.58f
    }
}

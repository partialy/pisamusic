package cn.partialy.pm.ui.player.theme.render.progress

import cn.partialy.pm.ui.player.theme.render.SeekBarTrackGeometry

/**
 * 轨道坐标辅助工具：复用 SeekBarTrackGeometry，保证与原生 SeekBar padding/thumbOffset/RTL 严格一致，
 * 同时为进度条渲染器提供安全内缩的视觉起止点（防止滑块光晕/土星环在 0% / 100% 处被裁切）。
 */
object TrackGeometry {

    data class VisualSpan(
        val startX: Float,
        val endX: Float,
        val centerY: Float,
        val thumbX: Float,
        val playedLeft: Float,
        val playedRight: Float,
        val isRtl: Boolean,
    ) {
        val spanWidth: Float
            get() = (endX - startX).coerceAtLeast(1f)

        val playedWidth: Float
            get() = (playedRight - playedLeft).coerceAtLeast(0f)
    }

    fun resolveVisualSpan(
        geometry: SeekBarTrackGeometry,
        progressFraction: Float,
        minEdgeInsetPx: Float = 0f,
    ): VisualSpan {
        val left = maxOf(geometry.trackLeft, minEdgeInsetPx).coerceIn(0f, geometry.width.toFloat())
        val right = minOf(geometry.trackRight, geometry.width - minEdgeInsetPx).coerceIn(left, geometry.width.toFloat())
        val clamped = progressFraction.coerceIn(0f, 1f)
        val thumbX = if (geometry.isRtl) {
            right - (right - left) * clamped
        } else {
            left + (right - left) * clamped
        }
        val playedLeft = if (geometry.isRtl) thumbX else left
        val playedRight = if (geometry.isRtl) right else thumbX
        return VisualSpan(
            startX = left,
            endX = right,
            centerY = geometry.trackCenterY,
            thumbX = thumbX,
            playedLeft = playedLeft,
            playedRight = playedRight,
            isRtl = geometry.isRtl,
        )
    }
}

package cn.partialy.pm.ui.player

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.view.View

/**
 * 嵌入播放器转场的锚点静止快照（MiniPlayer 胶囊 / 悬浮底栏封面圆岛 / 通用回退矩形）。
 * 所有坐标均统一在 `overlayRoot` 窗口局部坐标系下测量。
 */
internal data class PlayerAnchorSnapshot(
    val anchorView: View?,
    val containerBounds: PlayerJellySpringMath.RectBounds,
    val cornerRadiusPx: Float,
    val coverView: View? = null,
    val coverBounds: PlayerJellySpringMath.RectBounds? = null,
    val coverCornerRadiusPx: Float = 0f,
    val coverRotationDeg: Float = 0f,
    val coverDrawable: Drawable? = null,
    val initialPressScale: Float = 1f,
    val titleView: View? = null,
    val titleBounds: PlayerJellySpringMath.RectBounds? = null,
    val titleBaselineY: Float = 0f,
    val titleTextSizePx: Float = 0f,
    val titleTextColor: Int = 0xFFFFFFFF.toInt(),
    val subtitleTextColor: Int = DEFAULT_MINI_SUBTITLE_COLOR,
    val titleLeftLocalX: Float = 0f,
    val titleBaselineLocalY: Float = 0f,
    val titleWidthPx: Float = 0f,
    val miniFormattedTitle: CharSequence? = null,
    val songTitle: String = "",
    val artistName: String = "",
    val wideMiniPlayer: Boolean = false,
    val miniSurfaceColor: Int = DEFAULT_MINI_SURFACE_COLOR,
    val miniSurfaceAlphaFraction: Float = 1f,
    val miniSurfaceStrokeColor: Int = 0,
    val miniCardElevationPx: Float = 0f,
    val vinylBounds: PlayerJellySpringMath.RectBounds? = null,
    val leadingControls: PlayerMiniControlsSnapshot? = null,
    val trailingControls: PlayerMiniControlsSnapshot? = null,
    val controlsGapToTitlePx: Float = 0f,
    val glassSourceView: cn.partialy.pm.ui.widget.PmFeatheredGlassView? = null,
    val useLiveGlassBackdrop: Boolean = false,
) {
    companion object {
        const val DEFAULT_MINI_SURFACE_COLOR: Int = 0xFF1E2126.toInt()
        const val DEFAULT_MINI_SUBTITLE_COLOR: Int = 0xB8FFFFFF.toInt()
    }
}

internal data class PlayerMiniControlsSnapshot(
    val bitmap: Bitmap,
    val leftInsetPx: Float,
    val rightInsetPx: Float,
    val topInsetPx: Float,
)

/**
 * 嵌入播放器转场的目标静止快照（画廊中心卡 / 大封面 / 歌词小封面、基线标题与主背景色）。
 * 所有坐标均统一在 `overlayRoot` 窗口局部坐标系下测量。
 */
internal data class PlayerTargetSnapshot(
    val coverView: View? = null,
    val coverBounds: PlayerJellySpringMath.RectBounds? = null,
    val coverCornerRadiusPx: Float = 0f,
    val coverDrawable: Drawable? = null,
    val isGalleryCenterCover: Boolean = false,
    val titleView: View? = null,
    val titleBounds: PlayerJellySpringMath.RectBounds? = null,
    val titleBaselineY: Float = 0f,
    val titleTextSizePx: Float = 0f,
    val titleCentered: Boolean = false,
    val backdropColor: Int = DEFAULT_BACKDROP_COLOR,
) {
    companion object {
        const val DEFAULT_BACKDROP_COLOR: Int = 0xFF14161D.toInt()
    }
}

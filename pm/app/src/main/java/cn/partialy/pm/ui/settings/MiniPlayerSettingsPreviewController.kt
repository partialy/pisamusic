package cn.partialy.pm.ui.settings

import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import cn.partialy.pm.R
import cn.partialy.pm.databinding.IncludeSettingsPlayerMiniPreviewHeaderBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.home.MiniPlayerCoverMotion
import cn.partialy.pm.ui.home.MiniPlayerPressFeedback
import cn.partialy.pm.ui.player.background.CoverFlowPaletteExtractor
import cn.partialy.pm.ui.widget.MiniPlayerAccentPalette
import cn.partialy.pm.ui.widget.MiniPlayerAppearanceConfig
import cn.partialy.pm.ui.widget.MiniPlayerBackdropMode
import cn.partialy.pm.ui.widget.MiniPlayerWaterPalette
import cn.partialy.pm.ui.widget.MiniPlayerWaterTintMode
import cn.partialy.pm.ui.widget.PlaybackButtonStateRenderer
import cn.partialy.pm.ui.widget.PmFeatheredGlassView
import cn.partialy.pm.utils.AudioEmbeddedArtReader
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.utils.SongCoverUrl
import coil.load
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * 播放器设置页顶部「52dp 悬浮迷你播放器材质实时预览」可复用控制器。
 * 直接复用 `@layout/home_mini_player` 与 `MiniPlayerSparklingWaterView`，支持 4 种底板模式、
 * 色调联动、点击波纹与宿主生命周期启停帧门控。
 */
internal class MiniPlayerSettingsPreviewController(
    private val activity: ComponentActivity,
    parent: ViewGroup,
) {
    private val binding = IncludeSettingsPlayerMiniPreviewHeaderBinding.inflate(
        LayoutInflater.from(activity),
        parent,
        false,
    )
    private val preview = binding.previewMiniPlayer
    private val density = activity.resources.displayMetrics.density
    private val isNight = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES

    private val coverMotion = MiniPlayerCoverMotion(preview.miniPlayerCover)
    private val playRenderer = PlaybackButtonStateRenderer(
        imageView = preview.miniPlayerPlayButton,
        animated = true,
        bufferingStyle = PlaybackButtonStateRenderer.BufferingStyle.EXTERNAL_RING,
    )
    private val playPressFeedback = MiniPlayerPressFeedback.attach(
        touchTarget = preview.miniPlayerPlayHost,
        visualTarget = preview.miniPlayerPlayVisual,
        pressedScale = 0.88f,
        pressedAlpha = 0.85f,
    )
    private val queuePressFeedback = MiniPlayerPressFeedback.attach(
        touchTarget = preview.miniPlayerQueueHost,
        visualTarget = preview.miniPlayerQueueButton,
        pressedScale = 0.88f,
        pressedAlpha = 0.80f,
    )
    private val paletteExtractor = CoverFlowPaletteExtractor()

    private var previewPlaying = true
    private var previewCoverPalette: MiniPlayerAccentPalette? = null
    private var lastConfig: MiniPlayerAppearanceConfig = MiniPlayerAppearanceConfig()
    private var lastSongKey: String? = null
    private var released = false

    val root: View get() = binding.root

    init {
        preview.miniPlayerCard.translationY = 0f
        preview.miniPlayerGlassView.isVisible = false
        preview.miniPlayerProgressRing.setPreviewFraction(0.38f, buffering = false)
        preview.miniPlayerWaterView.onPaletteInterpolated = { palette ->
            if (!released && lastConfig.backdropMode.isWaterEnabled) {
                applyAccent(palette)
            }
        }
        preview.miniPlayerPlayHost.setOnClickListener {
            previewPlaying = !previewPlaying
            if (lastConfig.backdropMode.isWaterEnabled) {
                preview.miniPlayerWaterView.triggerRippleAtViewCenter(preview.miniPlayerPlayHost)
            }
            applyCurrentState(animatePalette = false)
        }
        preview.miniPlayerQueueHost.setOnClickListener {
            if (lastConfig.backdropMode.isWaterEnabled) {
                preview.miniPlayerWaterView.triggerRippleAtViewCenter(preview.miniPlayerQueueHost)
            }
        }
    }

    fun bind(config: MiniPlayerAppearanceConfig, currentSong: SongInfo?, modeLabel: CharSequence) {
        if (released) return
        lastConfig = config.normalized()
        binding.playerMiniPreviewModeChip.text = modeLabel
        bindSongInfo(currentSong)
        applyCurrentState(animatePalette = true)
    }

    fun setActive(active: Boolean) {
        if (released) return
        val waterRunning = active && lastConfig.backdropMode.isWaterEnabled
        preview.miniPlayerWaterView.setActive(waterRunning)
        preview.miniPlayerProgressRing.setActive(active)
        coverMotion.setActive(active)
    }

    fun release() {
        if (released) return
        released = true
        preview.miniPlayerWaterView.onPaletteInterpolated = null
        preview.miniPlayerWaterView.setActive(false)
        preview.miniPlayerWaterView.release()
        preview.miniPlayerGlassView.bindBackdropSource(null, null)
        preview.miniPlayerProgressRing.setActive(false)
        preview.miniPlayerProgressRing.release()
        coverMotion.release()
        playPressFeedback.release()
        queuePressFeedback.release()
        playRenderer.release()
    }

    private fun bindSongInfo(song: SongInfo?) {
        val key = song?.let { "${it.type}_${it.id}" } ?: "preview_default"
        if (lastSongKey == key) return
        lastSongKey = key

        val name = song?.name?.takeIf { it.isNotBlank() }
            ?: activity.getString(R.string.mini_player_water_preview_song_name)
        val artist = song?.artist?.takeIf { it.isNotBlank() }
            ?: activity.getString(R.string.mini_player_water_preview_song_artist)
        val sep = " - "
        val full = "$name$sep$artist"
        preview.miniPlayerSongTitle.text = SpannableStringBuilder(full).apply {
            setSpan(
                ForegroundColorSpan(ContextCompat.getColor(activity, R.color.home_mini_player_title)),
                0, name.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            setSpan(StyleSpan(Typeface.BOLD), 0, name.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(
                ForegroundColorSpan(ContextCompat.getColor(activity, R.color.home_mini_player_subtitle)),
                name.length + sep.length, full.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }

        if (song != null) {
            if (song.type == SongType.LOCAL && song.embeddedCoverArt?.isNotEmpty() != true) {
                activity.lifecycleScope.launch {
                    val bytes = withContext(Dispatchers.IO) {
                        AudioEmbeddedArtReader.readEmbeddedCoverBytes(activity, song.id)
                    }
                    if (released) return@launch
                    preview.miniPlayerCover.load(song.embeddedCoverArt ?: bytes) {
                        placeholder(R.drawable.default_music_cover)
                        error(R.drawable.default_music_cover)
                        fallback(R.drawable.default_music_cover)
                        listener(onSuccess = { _, res -> extractPalette(res.drawable) })
                    }
                }
            } else {
                preview.miniPlayerCover.load(SongCoverUrl.getSongCoverData(song, SongCoverUrl.SIZE_SMALL)) {
                    placeholder(R.drawable.default_music_cover)
                    error(R.drawable.default_music_cover)
                    fallback(R.drawable.default_music_cover)
                    listener(onSuccess = { _, res -> extractPalette(res.drawable) })
                }
            }
        } else {
            preview.miniPlayerCover.setImageResource(R.drawable.default_music_cover)
        }
    }

    private fun extractPalette(drawable: Drawable) {
        activity.lifecycleScope.launch {
            val colors = paletteExtractor.extractColors(drawable)
            if (released) return@launch
            previewCoverPalette = colors.firstOrNull()?.let { MiniPlayerWaterPalette.deriveFromPrimary(it) }
            if (lastConfig.backdropMode.isWaterEnabled && lastConfig.tintMode == MiniPlayerWaterTintMode.FOLLOW_COVER) {
                applyCurrentState(animatePalette = true)
            }
        }
    }

    private fun applyCurrentState(animatePalette: Boolean) {
        val safe = lastConfig
        val mode = safe.backdropMode
        val navEffect = SettingsPrefs.getBottomNavEffect(activity)
        val useLiquid = mode.isFollowBottomNav &&
            navEffect == SettingsPrefs.BottomNavEffect.LiquidGlass &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        val useFollowFrosted = mode.isFollowBottomNav &&
            (navEffect == SettingsPrefs.BottomNavEffect.Frosted ||
                (navEffect == SettingsPrefs.BottomNavEffect.LiquidGlass &&
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU))

        when {
            mode.isWaterEnabled -> {
                preview.miniPlayerGlassView.useBottomNavLiquidMaterial = false
                preview.miniPlayerGlassView.liquidGlassEnabled = false
                preview.miniPlayerGlassView.frostedLensEnabled = false
                preview.miniPlayerGlassView.frostedLensChromeEnabled = true
                preview.miniPlayerGlassView.bindBackdropSource(null, null)
                preview.miniPlayerGlassView.isVisible = false
                preview.miniPlayerWaterView.isVisible = true
                preview.miniPlayerCard.setCardBackgroundColor(Color.TRANSPARENT)
                preview.miniPlayerCard.cardElevation = 0f
                preview.miniPlayerCard.foreground =
                    ContextCompat.getDrawable(activity, R.drawable.bg_mini_player_water_stroke)?.mutate()
                preview.miniPlayerWaterView.drawSolidFallbackBackground = true
                preview.miniPlayerWaterView.applyConfig(safe.copy(backdropMode = MiniPlayerBackdropMode.WATER))
                preview.miniPlayerWaterView.setPlaybackState(
                    playing = previewPlaying,
                    buffering = false,
                    playWhenReady = previewPlaying,
                )
                val palette = resolvePalette(safe)
                preview.miniPlayerWaterView.setTargetPalette(palette, animate = animatePalette)
                if (!animatePalette) applyAccent(palette)
            }
            useLiquid -> {
                preview.miniPlayerWaterView.setActive(false)
                preview.miniPlayerWaterView.isVisible = false
                preview.miniPlayerCard.setCardBackgroundColor(Color.TRANSPARENT)
                preview.miniPlayerCard.cardElevation = 0f
                preview.miniPlayerCard.foreground = null
                preview.miniPlayerGlassView.featherEdge = PmFeatheredGlassView.FeatherEdge.NONE
                preview.miniPlayerGlassView.edgeFeatherEnabled = false
                preview.miniPlayerGlassView.useBottomNavLiquidMaterial = true
                preview.miniPlayerGlassView.liquidGlassEnabled = true
                preview.miniPlayerGlassView.frostedLensEnabled = false
                preview.miniPlayerGlassView.frostedLensChromeEnabled = true
                preview.miniPlayerGlassView.frostedGlassEnabled = true
                preview.miniPlayerGlassView.setSurfaceColors(
                    tintColor = ContextCompat.getColor(activity, R.color.floating_nav_glass_surface),
                    fallbackColor = ContextCompat.getColor(activity, R.color.floating_nav_solid_surface),
                )
                preview.miniPlayerGlassView.glassProgress = 1f
                preview.miniPlayerGlassView.isVisible = true
                val exclude = preview.miniPlayerCard.parent as? View
                val source = exclude?.parent as? View
                preview.miniPlayerGlassView.bindBackdropSource(source, exclude)
                preview.miniPlayerGlassView.notifyBackdropChanged()
                applyAccent(MiniPlayerWaterPalette.ICE_BLUE)
            }
            useFollowFrosted -> {
                preview.miniPlayerWaterView.setActive(false)
                preview.miniPlayerWaterView.isVisible = false
                preview.miniPlayerCard.setCardBackgroundColor(Color.TRANSPARENT)
                preview.miniPlayerCard.cardElevation = 0f
                preview.miniPlayerCard.foreground = null
                preview.miniPlayerGlassView.featherEdge = PmFeatheredGlassView.FeatherEdge.NONE
                preview.miniPlayerGlassView.edgeFeatherEnabled = false
                preview.miniPlayerGlassView.useBottomNavLiquidMaterial = false
                preview.miniPlayerGlassView.liquidGlassEnabled = false
                preview.miniPlayerGlassView.frostedLensEnabled = true
                preview.miniPlayerGlassView.frostedLensChromeEnabled = true
                preview.miniPlayerGlassView.frostedGlassEnabled = true
                preview.miniPlayerGlassView.setSurfaceColors(
                    tintColor = ContextCompat.getColor(activity, R.color.floating_nav_glass_surface),
                    fallbackColor = ContextCompat.getColor(activity, R.color.floating_nav_solid_surface),
                )
                preview.miniPlayerGlassView.glassProgress = 1f
                preview.miniPlayerGlassView.isVisible = true
                val exclude = preview.miniPlayerCard.parent as? View
                val source = exclude?.parent as? View
                preview.miniPlayerGlassView.bindBackdropSource(source, exclude)
                preview.miniPlayerGlassView.notifyBackdropChanged()
                applyAccent(MiniPlayerWaterPalette.ICE_BLUE)
            }
            else -> {
                preview.miniPlayerGlassView.useBottomNavLiquidMaterial = false
                preview.miniPlayerGlassView.liquidGlassEnabled = false
                preview.miniPlayerGlassView.frostedLensEnabled = false
                preview.miniPlayerGlassView.frostedLensChromeEnabled = true
                preview.miniPlayerGlassView.bindBackdropSource(null, null)
                preview.miniPlayerGlassView.isVisible = false
                preview.miniPlayerWaterView.setActive(false)
                preview.miniPlayerWaterView.isVisible = false
                preview.miniPlayerCard.setCardBackgroundColor(
                    ContextCompat.getColor(activity, R.color.home_mini_player_bg),
                )
                preview.miniPlayerCard.cardElevation = 3f * density
                preview.miniPlayerCard.foreground = null
                applyAccent(MiniPlayerWaterPalette.ICE_BLUE)
            }
        }

        playRenderer.render(
            playbackState = Player.STATE_READY,
            isPlaying = previewPlaying,
            playWhenReady = previewPlaying,
            animateAllowed = true,
        )
        coverMotion.reconcile(
            songKey = lastSongKey ?: "preview_default",
            isPlaying = previewPlaying,
        )
    }

    private fun resolvePalette(config: MiniPlayerAppearanceConfig): MiniPlayerAccentPalette = when (config.tintMode) {
        MiniPlayerWaterTintMode.FOLLOW_COVER -> previewCoverPalette ?: MiniPlayerWaterPalette.ICE_BLUE
        else -> MiniPlayerWaterPalette.resolveStatic(config)
    }

    private fun applyAccent(palette: MiniPlayerAccentPalette) {
        preview.miniPlayerProgressRing.setAccentColors(
            primary = palette.primary,
            light = palette.light,
            head = palette.ringHead,
            isNightMode = isNight,
        )
        (preview.miniPlayerPlayButton.background.mutate() as? GradientDrawable)?.setColor(palette.buttonPrimary)
        preview.miniPlayerPlayButton.imageTintList = ColorStateList.valueOf(Color.WHITE)

        val queueBg = if (isNight) 0x1AFFFFFF else ColorUtils.setAlphaComponent(palette.primary, 28)
        val queueIcon = if (isNight) ColorUtils.blendARGB(palette.light, Color.WHITE, 0.72f) else palette.primary
        (preview.miniPlayerQueueButton.background.mutate() as? GradientDrawable)?.setColor(queueBg)
        preview.miniPlayerQueueButton.imageTintList = ColorStateList.valueOf(queueIcon)

        if (lastConfig.backdropMode.isWaterEnabled) {
            val strokeColor = if (isNight) {
                ColorUtils.setAlphaComponent(palette.light, 56)
            } else {
                ColorUtils.setAlphaComponent(palette.primary, 41)
            }
            (preview.miniPlayerCard.foreground as? GradientDrawable)
                ?.setStroke((1f * density).roundToInt().coerceAtLeast(1), strokeColor)
        }
    }
}

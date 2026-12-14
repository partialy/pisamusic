package cn.partialy.pm.ui.dialog

import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import cn.partialy.pm.R
import cn.partialy.pm.databinding.BottomSheetMiniPlayerWaterSettingsBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.home.MiniPlayerCoverMotion
import cn.partialy.pm.ui.home.MiniPlayerPressFeedback
import cn.partialy.pm.ui.insets.PmImeAnimationController
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImeBindingHandle
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeSubscription
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.player.background.CoverFlowPaletteExtractor
import cn.partialy.pm.ui.widget.MiniPlayerAccentPalette
import cn.partialy.pm.ui.widget.MiniPlayerAppearanceConfig
import cn.partialy.pm.ui.widget.MiniPlayerAutoRippleFrequency
import cn.partialy.pm.ui.widget.MiniPlayerBackdropMode
import cn.partialy.pm.ui.widget.MiniPlayerWaterPalette
import cn.partialy.pm.ui.widget.MiniPlayerWaterTintMode
import cn.partialy.pm.ui.widget.PlaybackButtonStateRenderer
import cn.partialy.pm.utils.AudioEmbeddedArtReader
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.utils.SongCoverUrl
import coil.load
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 气泡水高级设置 BottomSheet：
 * 头部内嵌可交互 52dp 模拟预览条，支持实时调参、色调与自定义双色选取、渲染帧率切换及恢复默认。
 */
internal object MiniPlayerWaterSettingsBottomSheet {

    fun show(
        activity: ComponentActivity,
        currentSong: SongInfo?,
        onSaved: () -> Unit,
        targetId: Int = 0,
        onDismiss: (() -> Unit)? = null,
    ) {
        val dialog = PmBottomSheet.createDialog(activity)
        val binding = BottomSheetMiniPlayerWaterSettingsBinding.inflate(dialog.layoutInflater)
        dialog.setContentView(binding.root)

        var draft = SettingsPrefs.getMiniPlayerAppearanceConfig(activity)
        var syncing = false
        var previewPlaying = true
        var previewCoverPalette: MiniPlayerAccentPalette? = null

        val preview = binding.previewMiniPlayer
        preview.miniPlayerCard.translationY = 0f
        preview.miniPlayerGlassView.visibility = View.GONE
        preview.miniPlayerCard.setCardBackgroundColor(Color.TRANSPARENT)
        preview.miniPlayerCard.cardElevation = 0f
        preview.miniPlayerCard.foreground =
            ContextCompat.getDrawable(activity, R.drawable.bg_mini_player_water_stroke)?.mutate()

        val coverMotion = MiniPlayerCoverMotion(preview.miniPlayerCover)
        val playRenderer = PlaybackButtonStateRenderer(
            imageView = preview.miniPlayerPlayButton,
            animated = true,
            bufferingStyle = PlaybackButtonStateRenderer.BufferingStyle.EXTERNAL_RING,
        )
        val playPressFeedback = MiniPlayerPressFeedback.attach(
            touchTarget = preview.miniPlayerPlayHost,
            visualTarget = preview.miniPlayerPlayVisual,
            pressedScale = 0.88f,
            pressedAlpha = 0.85f,
        )
        val queuePressFeedback = MiniPlayerPressFeedback.attach(
            touchTarget = preview.miniPlayerQueueHost,
            visualTarget = preview.miniPlayerQueueButton,
            pressedScale = 0.88f,
            pressedAlpha = 0.80f,
        )

        val density = activity.resources.displayMetrics.density
        val isNight = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

        fun applyPreviewAccent(palette: MiniPlayerAccentPalette) {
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

            val strokeColor = if (isNight) {
                ColorUtils.setAlphaComponent(palette.light, 56)
            } else {
                ColorUtils.setAlphaComponent(palette.primary, 41)
            }
            (preview.miniPlayerCard.foreground as? GradientDrawable)
                ?.setStroke((1f * density).roundToInt().coerceAtLeast(1), strokeColor)
        }

        fun resolvePreviewPalette(): MiniPlayerAccentPalette = when (draft.tintMode) {
            MiniPlayerWaterTintMode.FOLLOW_COVER -> previewCoverPalette ?: MiniPlayerWaterPalette.ICE_BLUE
            else -> MiniPlayerWaterPalette.resolveStatic(draft)
        }

        fun updatePreview(animatePalette: Boolean = true) {
            val safe = draft.normalized()
            val previewWaterConfig = safe.copy(
                backdropMode = if (safe.backdropMode.isWaterEnabled) {
                    MiniPlayerBackdropMode.WATER_SOLID
                } else {
                    MiniPlayerBackdropMode.WATER_SOLID
                },
            )
            preview.miniPlayerWaterView.applyConfig(previewWaterConfig)
            preview.miniPlayerWaterView.setPlaybackState(
                playing = previewPlaying,
                buffering = false,
                playWhenReady = previewPlaying,
            )
            val palette = resolvePreviewPalette()
            preview.miniPlayerWaterView.setTargetPalette(palette, animate = animatePalette)
            if (!animatePalette) {
                applyPreviewAccent(palette)
            }
            playRenderer.render(
                playbackState = Player.STATE_READY,
                isPlaying = previewPlaying,
                playWhenReady = previewPlaying,
                animateAllowed = true,
            )
            coverMotion.reconcile(
                songKey = currentSong?.let { "${it.type}_${it.id}" } ?: "preview_song",
                isPlaying = previewPlaying,
            )
            preview.miniPlayerProgressRing.setPreviewFraction(0.38f, buffering = false)
        }

        fun updateCustomSwatchViews() {
            val isCustom = draft.tintMode == MiniPlayerWaterTintMode.CUSTOM
            binding.customColorRow.isVisible = isCustom
            if (!isCustom) return
            val palette = MiniPlayerWaterPalette.deriveFromPrimary(draft.customPrimaryColor, draft.customAccentColor)
            val strokePx = (1f * density).roundToInt().coerceAtLeast(1)
            val strokeColor = if (isNight) 0x38FFFFFF else 0x260F172A
            binding.customPrimarySwatch.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(draft.customPrimaryColor)
                setStroke(strokePx, strokeColor)
            }
            binding.customAccentSwatch.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(palette.light)
                setStroke(strokePx, strokeColor)
            }
        }

        fun loadDraftToControls(animatePalette: Boolean = true) {
            syncing = true
            val safe = draft.normalized()
            draft = safe

            binding.bubbleCountSlider.max =
                MiniPlayerAppearanceConfig.BUBBLE_COUNT_RANGE.last - MiniPlayerAppearanceConfig.BUBBLE_COUNT_RANGE.first
            binding.bubbleCountSlider.progress =
                safe.bubbleCount - MiniPlayerAppearanceConfig.BUBBLE_COUNT_RANGE.first
            binding.bubbleCountValue.text =
                activity.getString(R.string.mini_player_water_bubble_count_value, safe.bubbleCount)

            binding.riseSpeedSlider.max = (200 - 40) / 5
            binding.riseSpeedSlider.progress = (safe.riseSpeedX100 - 40) / 5
            binding.riseSpeedValue.text = String.format(Locale.US, "%.2f×", safe.riseSpeedX100 / 100f)

            binding.bubbleAlphaSlider.max = (160 - 40) / 5
            binding.bubbleAlphaSlider.progress = (safe.bubbleAlphaX100 - 40) / 5
            binding.bubbleAlphaValue.text = String.format(Locale.US, "%.2f×", safe.bubbleAlphaX100 / 100f)

            binding.rippleDurationSlider.max = (3400 - 1000) / 50
            binding.rippleDurationSlider.progress = (safe.rippleDurationMs - 1000) / 50
            binding.rippleDurationValue.text =
                activity.getString(R.string.mini_player_water_ripple_duration_value, safe.rippleDurationMs)

            binding.rippleAlphaSlider.max = (160 - 40) / 5
            binding.rippleAlphaSlider.progress = (safe.rippleAlphaX100 - 40) / 5
            binding.rippleAlphaValue.text = String.format(Locale.US, "%.2f×", safe.rippleAlphaX100 / 100f)

            binding.pushStrengthSlider.max = 220 / 10
            binding.pushStrengthSlider.progress = safe.pushStrengthX100 / 10
            binding.pushStrengthValue.text = String.format(Locale.US, "%.2f×", safe.pushStrengthX100 / 100f)

            binding.tintModeGroup.setSelectedId(
                when (safe.tintMode) {
                    MiniPlayerWaterTintMode.ICE_BLUE -> "tintIceBlue"
                    MiniPlayerWaterTintMode.MINT_SODA -> "tintMintSoda"
                    MiniPlayerWaterTintMode.PEACH_FIZZ -> "tintPeachFizz"
                    MiniPlayerWaterTintMode.FOLLOW_COVER -> "tintFollowCover"
                    MiniPlayerWaterTintMode.CUSTOM -> "tintCustom"
                },
            )
            binding.fpsGroup.setSelectedId(
                when (safe.targetFps) {
                    60 -> "fps60"
                    90 -> "fps90"
                    120 -> "fps120"
                    0 -> "fpsUnlimited"
                    else -> "fps30"
                },
            )
            binding.autoRippleGroup.setSelectedId(
                when (safe.autoRippleFrequency) {
                    MiniPlayerAutoRippleFrequency.FAST -> "autoRippleFast"
                    MiniPlayerAutoRippleFrequency.RECOMMENDED -> "autoRippleRecommended"
                    MiniPlayerAutoRippleFrequency.SLOW -> "autoRippleSlow"
                    MiniPlayerAutoRippleFrequency.OFF -> "autoRippleOff"
                },
            )
            updateCustomSwatchViews()
            syncing = false
            updatePreview(animatePalette = animatePalette)
        }

        // 预览条文案、封面与交互
        val titleText = currentSong?.let {
            val sep = " - "
            val full = "${it.name}$sep${it.artist}"
            SpannableStringBuilder(full).apply {
                setSpan(
                    ForegroundColorSpan(ContextCompat.getColor(activity, R.color.home_mini_player_title)),
                    0, it.name.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
                setSpan(StyleSpan(Typeface.BOLD), 0, it.name.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(
                    ForegroundColorSpan(ContextCompat.getColor(activity, R.color.home_mini_player_subtitle)),
                    it.name.length + sep.length, full.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
        } ?: run {
            val name = activity.getString(R.string.mini_player_water_preview_song_name)
            val artist = activity.getString(R.string.mini_player_water_preview_song_artist)
            val full = "$name - $artist"
            SpannableStringBuilder(full).apply {
                setSpan(
                    ForegroundColorSpan(ContextCompat.getColor(activity, R.color.home_mini_player_title)),
                    0, name.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
                setSpan(StyleSpan(Typeface.BOLD), 0, name.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(
                    ForegroundColorSpan(ContextCompat.getColor(activity, R.color.home_mini_player_subtitle)),
                    name.length + 3, full.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
        }
        preview.miniPlayerSongTitle.text = titleText

        val paletteExtractor = CoverFlowPaletteExtractor()
        fun extractPreviewPalette(drawable: Drawable) {
            activity.lifecycleScope.launch {
                val colors = paletteExtractor.extractColors(drawable)
                previewCoverPalette = colors.firstOrNull()?.let { MiniPlayerWaterPalette.deriveFromPrimary(it) }
                if (draft.tintMode == MiniPlayerWaterTintMode.FOLLOW_COVER) {
                    updatePreview(animatePalette = true)
                }
            }
        }

        if (currentSong != null) {
            if (currentSong.type == SongType.LOCAL && currentSong.embeddedCoverArt?.isNotEmpty() != true) {
                activity.lifecycleScope.launch {
                    val bytes = withContext(Dispatchers.IO) {
                        AudioEmbeddedArtReader.readEmbeddedCoverBytes(activity, currentSong.id)
                    }
                    preview.miniPlayerCover.load(currentSong.embeddedCoverArt ?: bytes) {
                        placeholder(R.drawable.default_music_cover)
                        error(R.drawable.default_music_cover)
                        fallback(R.drawable.default_music_cover)
                        listener(onSuccess = { _, result -> extractPreviewPalette(result.drawable) })
                    }
                }
            } else {
                preview.miniPlayerCover.load(SongCoverUrl.getSongCoverData(currentSong, SongCoverUrl.SIZE_SMALL)) {
                    placeholder(R.drawable.default_music_cover)
                    error(R.drawable.default_music_cover)
                    fallback(R.drawable.default_music_cover)
                    listener(onSuccess = { _, result -> extractPreviewPalette(result.drawable) })
                }
            }
        } else {
            preview.miniPlayerCover.setImageResource(R.drawable.default_music_cover)
        }

        preview.miniPlayerWaterView.onPaletteInterpolated = { palette ->
            applyPreviewAccent(palette)
        }
        preview.miniPlayerPlayHost.setOnClickListener {
            previewPlaying = !previewPlaying
            preview.miniPlayerWaterView.triggerRippleAtViewCenter(preview.miniPlayerPlayHost)
            updatePreview(animatePalette = false)
        }
        preview.miniPlayerQueueHost.setOnClickListener {
            preview.miniPlayerWaterView.triggerRippleAtViewCenter(preview.miniPlayerQueueHost)
        }

        fun bindSlider(
            slider: SeekBar,
            label: TextView,
            onProgress: (Int) -> String,
        ) {
            slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val text = onProgress(progress)
                    label.text = text
                    ViewCompat.setStateDescription(slider, text)
                    if (fromUser && !syncing) {
                        updatePreview(animatePalette = false)
                    }
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                    seekBar?.parent?.requestDisallowInterceptTouchEvent(true)
                }

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    seekBar?.parent?.requestDisallowInterceptTouchEvent(false)
                }
            })
        }

        bindSlider(binding.bubbleCountSlider, binding.bubbleCountValue) { p ->
            val v = MiniPlayerAppearanceConfig.BUBBLE_COUNT_RANGE.first + p
            if (!syncing) draft = draft.copy(bubbleCount = v)
            activity.getString(R.string.mini_player_water_bubble_count_value, v)
        }
        bindSlider(binding.riseSpeedSlider, binding.riseSpeedValue) { p ->
            val v = 40 + p * 5
            if (!syncing) draft = draft.copy(riseSpeedX100 = v)
            String.format(Locale.US, "%.2f×", v / 100f)
        }
        bindSlider(binding.bubbleAlphaSlider, binding.bubbleAlphaValue) { p ->
            val v = 40 + p * 5
            if (!syncing) draft = draft.copy(bubbleAlphaX100 = v)
            String.format(Locale.US, "%.2f×", v / 100f)
        }
        bindSlider(binding.rippleDurationSlider, binding.rippleDurationValue) { p ->
            val v = 1000 + p * 50
            if (!syncing) draft = draft.copy(rippleDurationMs = v)
            activity.getString(R.string.mini_player_water_ripple_duration_value, v)
        }
        bindSlider(binding.rippleAlphaSlider, binding.rippleAlphaValue) { p ->
            val v = 40 + p * 5
            if (!syncing) draft = draft.copy(rippleAlphaX100 = v)
            String.format(Locale.US, "%.2f×", v / 100f)
        }
        bindSlider(binding.pushStrengthSlider, binding.pushStrengthValue) { p ->
            val v = p * 10
            if (!syncing) draft = draft.copy(pushStrengthX100 = v)
            String.format(Locale.US, "%.2f×", v / 100f)
        }

        binding.tintModeGroup.setStyle(PmSegmentStyle.Large)
        binding.tintModeGroup.submitItems(listOf(
            PmSegmentItem("tintIceBlue", "冰蓝"),
            PmSegmentItem("tintMintSoda", "薄荷"),
            PmSegmentItem("tintPeachFizz", "蜜桃"),
            PmSegmentItem("tintFollowCover", "封面"),
            PmSegmentItem("tintCustom", "自定义"),
        ), null, animate = false)
        binding.tintModeGroup.onItemSelected = selection@{ item ->
            if (syncing) return@selection
            val checkedId = item.id
            binding.tintModeGroup.setSelectedId(checkedId)
            if (!syncing) {
                val nextTint = when (checkedId) {
                    "tintMintSoda" -> MiniPlayerWaterTintMode.MINT_SODA
                    "tintPeachFizz" -> MiniPlayerWaterTintMode.PEACH_FIZZ
                    "tintFollowCover" -> MiniPlayerWaterTintMode.FOLLOW_COVER
                    "tintCustom" -> MiniPlayerWaterTintMode.CUSTOM
                    else -> MiniPlayerWaterTintMode.ICE_BLUE
                }
                draft = draft.copy(tintMode = nextTint)
                updateCustomSwatchViews()
                updatePreview(animatePalette = true)
            }
        }

        binding.customPrimaryButton.setOnClickListener {
            ColorPickerBottomSheet.show(
                activity = activity,
                initialColor = draft.customPrimaryColor,
                allowAlpha = false,
                title = activity.getString(R.string.mini_player_water_custom_pick_primary_title),
            ) { picked ->
                draft = draft.copy(tintMode = MiniPlayerWaterTintMode.CUSTOM, customPrimaryColor = picked)
                updateCustomSwatchViews()
                updatePreview(animatePalette = true)
            }
        }
        binding.customAccentButton.setOnClickListener {
            val initialAccent = draft.customAccentColor
                ?: MiniPlayerWaterPalette.deriveFromPrimary(draft.customPrimaryColor).light
            ColorPickerBottomSheet.show(
                activity = activity,
                initialColor = initialAccent,
                allowAlpha = false,
                title = activity.getString(R.string.mini_player_water_custom_pick_accent_title),
            ) { picked ->
                draft = draft.copy(tintMode = MiniPlayerWaterTintMode.CUSTOM, customAccentColor = picked)
                updateCustomSwatchViews()
                updatePreview(animatePalette = true)
            }
        }
        binding.customAccentAutoReset.setOnClickListener {
            draft = draft.copy(customAccentColor = null)
            updateCustomSwatchViews()
            updatePreview(animatePalette = true)
        }

        binding.fpsGroup.setStyle(PmSegmentStyle.Large)
        binding.fpsGroup.submitItems(listOf(
            PmSegmentItem("fps30", binding.root.context.getString(R.string.mini_player_water_fps_30)),
            PmSegmentItem("fps60", binding.root.context.getString(R.string.mini_player_water_fps_60)),
            PmSegmentItem("fps90", binding.root.context.getString(R.string.mini_player_water_fps_90)),
            PmSegmentItem("fps120", binding.root.context.getString(R.string.mini_player_water_fps_120)),
            PmSegmentItem("fpsUnlimited", binding.root.context.getString(R.string.mini_player_water_fps_unlimited)),
        ), null, animate = false)
        binding.fpsGroup.onItemSelected = selection@{ item ->
            if (syncing) return@selection
            val checkedId = item.id
            binding.fpsGroup.setSelectedId(checkedId)
            if (!syncing) {
                val fps = when (checkedId) {
                    "fps60" -> 60
                    "fps90" -> 90
                    "fps120" -> 120
                    "fpsUnlimited" -> 0
                    else -> 30
                }
                draft = draft.copy(targetFps = fps)
                updatePreview(animatePalette = false)
            }
        }

        binding.autoRippleGroup.setStyle(PmSegmentStyle.Large)
        binding.autoRippleGroup.submitItems(listOf(
            PmSegmentItem("autoRippleFast", binding.root.context.getString(R.string.mini_player_water_auto_ripple_fast)),
            PmSegmentItem("autoRippleRecommended", binding.root.context.getString(R.string.mini_player_water_auto_ripple_recommended)),
            PmSegmentItem("autoRippleSlow", binding.root.context.getString(R.string.mini_player_water_auto_ripple_slow)),
            PmSegmentItem("autoRippleOff", binding.root.context.getString(R.string.mini_player_water_auto_ripple_off)),
        ), null, animate = false)
        binding.autoRippleGroup.onItemSelected = selection@{ item ->
            if (syncing) return@selection
            val checkedId = item.id
            binding.autoRippleGroup.setSelectedId(checkedId)
            if (!syncing) {
                val freq = when (checkedId) {
                    "autoRippleFast" -> MiniPlayerAutoRippleFrequency.FAST
                    "autoRippleSlow" -> MiniPlayerAutoRippleFrequency.SLOW
                    "autoRippleOff" -> MiniPlayerAutoRippleFrequency.OFF
                    else -> MiniPlayerAutoRippleFrequency.RECOMMENDED
                }
                draft = draft.copy(autoRippleFrequency = freq)
                updatePreview(animatePalette = false)
                preview.miniPlayerWaterView.resetAutoRippleTimer(fireSoon = freq != MiniPlayerAutoRippleFrequency.OFF)
            }
        }

        binding.restoreDefaults.setOnClickListener {
            draft = draft.resetWaterParamsKeepingModeAndTint()
            loadDraftToControls(animatePalette = true)
        }
        binding.cancelButton.setOnClickListener { dialog.dismiss() }
        binding.saveButton.setOnClickListener {
            SettingsPrefs.setMiniPlayerAppearanceConfig(activity, draft)
            onSaved()
            dialog.dismiss()
        }

        loadDraftToControls(animatePalette = false)

        WindowController(
            activity = activity,
            dialog = dialog,
            binding = binding,
            onPreviewActiveChanged = { running ->
                preview.miniPlayerWaterView.setActive(running)
                preview.miniPlayerProgressRing.setActive(running)
                coverMotion.setActive(running)
            },
            onDispose = {
                coverMotion.release()
                playPressFeedback.release()
                queuePressFeedback.release()
                playRenderer.release()
                preview.miniPlayerProgressRing.release()
                preview.miniPlayerWaterView.release()
                preview.miniPlayerCard.onTouchDownListener = null
                onDismiss?.invoke()
            },
        ).show()
        cn.partialy.pm.ui.settings.SettingsDeepTarget.locate(binding.waterSettingsScroll, targetId)
    }

    private class WindowController(
        private val activity: ComponentActivity,
        private val dialog: BottomSheetDialog,
        private val binding: BottomSheetMiniPlayerWaterSettingsBinding,
        private val onPreviewActiveChanged: (Boolean) -> Unit,
        private val onDispose: () -> Unit,
    ) : DefaultLifecycleObserver {
        private var disposed = false
        private var hostVisible = false
        private var previewRunning = false
        private var sheet: FrameLayout? = null
        private val baseBottomPadding = binding.root.paddingBottom
        private var navigationBottom = 0
        private var imeVisible = false
        private var lastPreviewHeight = 0
        private var imeHandle: PmImeBindingHandle? = null
        private var imeSubscription: PmImeSubscription? = null
        private val layoutListener = ViewTreeObserver.OnGlobalLayoutListener { updateSize() }

        fun show() {
            activity.lifecycle.addObserver(this)
            dialog.setOnShowListener {
                sheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet)
                sheet?.let {
                    BottomSheetBehavior.from(it).apply {
                        skipCollapsed = true
                        state = BottomSheetBehavior.STATE_EXPANDED
                    }
                }
                hostVisible = activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                binding.root.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
                val handle = PmImeAnimationController.bind(
                    root = binding.root,
                    windowMode = PmImeWindowMode.OBSERVE_ONLY,
                    paddingMode = PmImePaddingMode.NONE,
                    strategy = PmImeAnimationStrategy.NONE,
                )
                imeHandle = handle
                imeSubscription = handle.addStateListener { state ->
                    navigationBottom = state.navBottomPx
                    imeVisible = state.imeVisible
                    updateSize()
                }
                updateSize()
            }
            dialog.setOnDismissListener { dispose() }
            dialog.show()
            PmMessage.register(dialog)
        }

        override fun onStart(owner: LifecycleOwner) {
            hostVisible = true
            updateSize()
        }

        override fun onStop(owner: LifecycleOwner) {
            hostVisible = false
            setPreviewRunning(false)
        }

        override fun onDestroy(owner: LifecycleOwner) {
            dialog.dismiss()
            dispose()
        }

        private fun updateSize() {
            val root = binding.root
            val container = sheet ?: return
            if (disposed || !dialog.isShowing) return
            val decor = dialog.window?.decorView ?: return
            val frame = Rect()
            decor.getWindowVisibleDisplayFrame(frame)
            val screenHeight = decor.rootView.height.takeIf { it > 0 }
                ?: activity.resources.displayMetrics.heightPixels
            val parentHeight = (container.parent as? View)?.height?.takeIf { it > 0 } ?: screenHeight
            val visibleHeight = frame.height().takeIf { it > 0 } ?: parentHeight
            val available = minOf(
                (screenHeight * 0.85f).roundToInt(),
                parentHeight,
                visibleHeight,
            ).coerceAtLeast(1)

            // One height owner: the sheet receives a bounded, exact height. The weighted
            // NestedScrollView gets the remainder after the fixed header, preview and footer.
            // Never manually measure already-laid-out children from a global layout callback.
            if (container.layoutParams.height != available) {
                container.layoutParams = container.layoutParams.apply { height = available }
            }
            val safeBottom = baseBottomPadding + (navigationBottom - container.paddingBottom).coerceAtLeast(0)
            if (root.paddingBottom != safeBottom) root.updatePadding(bottom = safeBottom)

            val density = activity.resources.displayMetrics.density
            fun dp(value: Int) = (value * density).roundToInt()
            val headerHeight = binding.waterSettingsHeader.height.takeIf { it > 0 } ?: dp(76)
            val footerHeight = binding.waterSettingsFooter.height.takeIf { it > 0 } ?: dp(68)
            if (binding.waterPreviewContainer.isVisible && binding.waterPreviewContainer.height > 0) {
                lastPreviewHeight = binding.waterPreviewContainer.height
            }
            val previewHeight = lastPreviewHeight.takeIf { it > 0 } ?: dp(104)
            val fixedHeight = container.paddingTop + container.paddingBottom +
                root.paddingTop + root.paddingBottom + headerHeight + footerHeight
            val showPreview = !imeVisible && available - fixedHeight >= previewHeight + dp(88)
            if (binding.waterPreviewContainer.isVisible != showPreview) {
                binding.waterPreviewContainer.isVisible = showPreview
            }
            setPreviewRunning(hostVisible && showPreview)
        }

        private fun setPreviewRunning(running: Boolean) {
            if (previewRunning == running) return
            previewRunning = running
            onPreviewActiveChanged(running)
        }

        private fun dispose() {
            if (disposed) return
            disposed = true
            setPreviewRunning(false)
            activity.lifecycle.removeObserver(this)
            if (binding.root.viewTreeObserver.isAlive) {
                binding.root.viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
            }
            imeSubscription?.dispose()
            imeSubscription = null
            imeHandle?.dispose()
            imeHandle = null
            onDispose()
            sheet = null
        }
    }
}

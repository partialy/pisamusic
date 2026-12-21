package cn.partialy.pm.ui.player.theme.widget

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.util.TypedValue
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivityPlayerBinding
import cn.partialy.pm.ui.player.theme.data.BuiltinThemeCatalog
import cn.partialy.pm.ui.player.theme.model.ButtonIconPackId
import cn.partialy.pm.ui.player.theme.model.ButtonShellScope
import cn.partialy.pm.ui.player.theme.model.ButtonShellStyle
import cn.partialy.pm.ui.player.theme.model.PlayerThemeMode
import cn.partialy.pm.ui.player.theme.model.ResolvedThemePlan
import cn.partialy.pm.ui.player.theme.model.ThemeButtonsSpec
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.widget.PlaybackButtonStateRenderer
import cn.partialy.pm.utils.LyricDisplayPrefs
import cn.partialy.pm.utils.SettingsPrefs
import coil.ImageLoader
import coil.decode.SvgDecoder
import coil.request.Disposable
import coil.request.ImageRequest
import java.io.File
import kotlin.math.roundToInt

/**
 * 按钮所属区域（用于底壳范围门控与视觉尺寸避让）。
 */
enum class PlayerButtonGroup {
    HEADER,
    ACTION,
    CONTROL,
}

/**
 * 纯 JVM 可测的按钮底壳作用范围与配色策略。
 */
object PlayerButtonStylePolicy {

    fun shouldApplyShell(
        shell: ButtonShellStyle,
        scope: ButtonShellScope,
        group: PlayerButtonGroup,
    ): Boolean {
        if (shell == ButtonShellStyle.NONE) return false
        return when (scope) {
            ButtonShellScope.ALL -> true
            ButtonShellScope.LOWER -> group == PlayerButtonGroup.ACTION || group == PlayerButtonGroup.CONTROL
            ButtonShellScope.CONTROLS -> group == PlayerButtonGroup.CONTROL
        }
    }

    fun shellDiameterDpFor(group: PlayerButtonGroup, isPrimaryPlayButton: Boolean): Float = when {
        isPrimaryPlayButton -> 56f
        group == PlayerButtonGroup.CONTROL -> 42f
        else -> 38f
    }

    fun parseColorOrDefault(hex: String?, fallback: Int): Int {
        val raw = hex?.trim()?.removePrefix("#") ?: return fallback
        return when (raw.length) {
            6 -> raw.toLongOrNull(16)?.let { (0xFF000000L or it).toInt() } ?: fallback
            8 -> raw.toLongOrNull(16)?.toInt() ?: fallback
            else -> fallback
        }
    }

    fun resolveIconSlotMap(
        buttons: ThemeButtonsSpec,
        themeAssetRootPath: String?,
    ): Pair<String?, Map<String, String>> {
        if (buttons.iconAssets.isNotEmpty()) {
            return themeAssetRootPath to buttons.iconAssets
        }
        val packRoot = when (buttons.iconPackId) {
            ButtonIconPackId.BUBBLE -> "${BuiltinThemeCatalog.ASSETS_ROOT}/${ThemeIds.THEME_SPARKLING_WATER}"
            ButtonIconPackId.FROST -> "${BuiltinThemeCatalog.ASSETS_ROOT}/${ThemeIds.THEME_WINTER_SNOW}"
            ButtonIconPackId.PM -> return null to emptyMap()
        }
        return packRoot to DEFAULT_PACK_ICON_FILES
    }

    private val DEFAULT_PACK_ICON_FILES: Map<String, String> = mapOf(
        ThemeIds.SLOT_COLLAPSE to "assets/icons/collapse.svg",
        ThemeIds.SLOT_SHARE to "assets/icons/share.svg",
        ThemeIds.SLOT_LOVE to "assets/icons/love.svg",
        ThemeIds.SLOT_LOVE_ACTIVE to "assets/icons/love_active.svg",
        ThemeIds.SLOT_EQ to "assets/icons/eq.svg",
        ThemeIds.SLOT_QUALITY to "assets/icons/quality.svg",
        ThemeIds.SLOT_COMMENT to "assets/icons/comment.svg",
        ThemeIds.SLOT_LISTEN_TOGETHER to "assets/icons/listen_together.svg",
        ThemeIds.SLOT_MORE to "assets/icons/more.svg",
        ThemeIds.SLOT_REPEAT to "assets/icons/repeat.svg",
        ThemeIds.SLOT_PREV to "assets/icons/prev.svg",
        ThemeIds.SLOT_PLAY to "assets/icons/play.svg",
        ThemeIds.SLOT_PAUSE to "assets/icons/pause.svg",
        ThemeIds.SLOT_NEXT to "assets/icons/next.svg",
        ThemeIds.SLOT_QUEUE to "assets/icons/queue.svg",
    )
}

/**
 * 播放页 13 键主题统一绑定器：
 * - 统一管理底壳材质（none/liquid/frosted/frozen）、SVG 语义槽位图标替换与单色着色
 * - 严格保留收藏红心、音效开启与一起听激活等业务语义状态色
 * - 转发按钮点击碎冰坐标，并提供冻结按钮列表供落雪层碰撞积雪
 */
internal class PlayerButtonThemeBinder(
    private val context: Context,
    private val binding: ActivityPlayerBinding,
    private val playbackButtonStateRenderer: PlaybackButtonStateRenderer,
    private val onButtonTap: ((slot: String, centerX: Float, centerY: Float) -> Unit)? = null,
) {
    private data class ButtonBinding(
        val slot: String,
        val button: ThemePlayerButton,
        val group: PlayerButtonGroup,
        val defaultIconRes: Int,
        val isPrimaryPlay: Boolean = false,
        val seed: Int,
    )

    private val svgImageLoader: ImageLoader by lazy {
        ImageLoader.Builder(context.applicationContext)
            .okHttpClient(cn.partialy.pm.logging.network.imageDiagnosticClient)
            .components { add(SvgDecoder.Factory()) }
            .build()
    }

    private val buttons: List<ButtonBinding> = listOf(
        ButtonBinding(ThemeIds.SLOT_COLLAPSE, binding.collapseButton, PlayerButtonGroup.HEADER, R.drawable.ic_chevron_down_24, seed = 1),
        ButtonBinding(ThemeIds.SLOT_ROTATE, binding.rotateButton, PlayerButtonGroup.HEADER, R.drawable.ic_rotate_screen_24, seed = 14),
        ButtonBinding(ThemeIds.SLOT_SHARE, binding.shareButton, PlayerButtonGroup.HEADER, R.drawable.ic_share_24, seed = 2),
        ButtonBinding(ThemeIds.SLOT_LOVE, binding.loveButton, PlayerButtonGroup.ACTION, R.drawable.ic_love_24, seed = 3),
        ButtonBinding(ThemeIds.SLOT_EQ, binding.audioEffectsButton, PlayerButtonGroup.ACTION, R.drawable.ic_equalizer_24, seed = 4),
        ButtonBinding(ThemeIds.SLOT_QUALITY, binding.qualityButton, PlayerButtonGroup.ACTION, R.drawable.ic_audio_quality_24, seed = 5),
        ButtonBinding(ThemeIds.SLOT_COMMENT, binding.commentButton, PlayerButtonGroup.ACTION, R.drawable.ic_sider_feedback_24, seed = 6),
        ButtonBinding(ThemeIds.SLOT_LISTEN_TOGETHER, binding.listenTogetherButton, PlayerButtonGroup.ACTION, R.drawable.ic_listen_together_24, seed = 7),
        ButtonBinding(ThemeIds.SLOT_MORE, binding.playerActionsButton, PlayerButtonGroup.ACTION, R.drawable.ic_more_24, seed = 8),
        ButtonBinding(ThemeIds.SLOT_REPEAT, binding.repeatButton, PlayerButtonGroup.CONTROL, R.drawable.ic_repeat_24, seed = 9),
        ButtonBinding(ThemeIds.SLOT_PREV, binding.previousButton, PlayerButtonGroup.CONTROL, R.drawable.ic_prev_new_24, seed = 10),
        ButtonBinding(ThemeIds.SLOT_PLAY, binding.playPauseButton, PlayerButtonGroup.CONTROL, R.drawable.ic_play_pause_pause, isPrimaryPlay = true, seed = 11),
        ButtonBinding(ThemeIds.SLOT_NEXT, binding.nextButton, PlayerButtonGroup.CONTROL, R.drawable.ic_next_new_24, seed = 12),
        ButtonBinding(ThemeIds.SLOT_QUEUE, binding.playListButton, PlayerButtonGroup.CONTROL, R.drawable.ic_play_queue_24, seed = 13),
    )

    private val activeDisposables = mutableListOf<Disposable>()
    private val loadedIcons = hashMapOf<String, Drawable>()
    private val rootLocation = IntArray(2)
    private val buttonLocation = IntArray(2)

    private var applyGeneration = 0
    private var currentIconTint: Int = Color.WHITE
    private var currentPlayMode: SettingsPrefs.PlayMode = SettingsPrefs.PlayMode.Order
    private var isLoved: Boolean = false
    private var isAudioEffectsEnabled: Boolean = false
    private var isListenTogetherActive: Boolean = false
    private var released = false

    private val borderlessRippleResId: Int by lazy {
        val out = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, out, true)
        out.resourceId
    }

    init {
        for (entry in buttons) {
            entry.button.onButtonTapFeedback = { btn, shattered ->
                if (!released && (shattered || btn.shellStyle == ButtonShellStyle.FROZEN)) {
                    dispatchTapPosition(entry.slot, btn)
                }
            }
        }
    }

    fun applyPlan(plan: ResolvedThemePlan) {
        if (released) return
        val generation = ++applyGeneration
        cancelPendingIconLoads()
        loadedIcons.clear()

        val spec = if (plan.mode == PlayerThemeMode.CLASSIC) {
            ThemeButtonsSpec()
        } else {
            plan.buttons
        }

        val shellStyle = spec.shellStyle
        val scope = spec.shellScope
        currentIconTint = if (plan.mode == PlayerThemeMode.CLASSIC) {
            Color.WHITE
        } else {
            PlayerButtonStylePolicy.parseColorOrDefault(spec.iconTint, Color.WHITE)
        }
        val shellTint = PlayerButtonStylePolicy.parseColorOrDefault(spec.shellTint, Color.rgb(188, 232, 255))

        for (entry in buttons) {
            val useShell = PlayerButtonStylePolicy.shouldApplyShell(shellStyle, scope, entry.group)
            val appliedShell = if (useShell) shellStyle else ButtonShellStyle.NONE
            val diameterDp = PlayerButtonStylePolicy.shellDiameterDpFor(entry.group, entry.isPrimaryPlay)
            entry.button.configureShell(
                style = appliedShell,
                shellTint = shellTint,
                diameterDp = diameterDp,
                isPrimary = entry.isPrimaryPlay,
                seed = entry.seed,
            )
            applyButtonBackground(entry, appliedShell)
        }

        val (assetRoot, slotMap) = if (plan.mode == PlayerThemeMode.CLASSIC) {
            null to emptyMap()
        } else {
            PlayerButtonStylePolicy.resolveIconSlotMap(spec, plan.assetRootPath)
        }

        if (slotMap.isEmpty() || assetRoot.isNullOrBlank()) {
            restoreClassicIcons()
            applyAllIconTints()
            return
        }

        // 先还原默认图标再异步覆盖自定义 SVG，保证任意槽位缺失时都有完整原生兜底
        restoreClassicIcons()
        applyAllIconTints()
        loadCustomIcons(generation, assetRoot, slotMap)
    }

    fun updateLoveState(loved: Boolean) {
        isLoved = loved
        applyLoveIconAndTint()
    }

    fun updateAudioEffectsState(enabled: Boolean) {
        isAudioEffectsEnabled = enabled
        applyAudioEffectsTint()
    }

    fun updateListenTogetherState(active: Boolean) {
        isListenTogetherActive = active
        applyListenTogetherTint()
    }

    fun updatePlayMode(mode: SettingsPrefs.PlayMode) {
        currentPlayMode = mode
        applyPlayModeIcon()
    }

    fun refreshSemanticTints() {
        applyAllIconTints()
    }

    fun frozenButtons(): List<ThemePlayerButton> =
        buttons.mapNotNull { entry ->
            entry.button.takeIf { it.shellStyle == ButtonShellStyle.FROZEN && it.visibility == android.view.View.VISIBLE }
        }

    fun release() {
        if (released) return
        released = true
        applyGeneration++
        cancelPendingIconLoads()
        loadedIcons.clear()
        for (entry in buttons) {
            entry.button.onButtonTapFeedback = null
        }
        svgImageLoader.shutdown()
    }

    private fun applyButtonBackground(entry: ButtonBinding, appliedShell: ButtonShellStyle) {
        when {
            entry.isPrimaryPlay -> {
                if (appliedShell == ButtonShellStyle.NONE) {
                    entry.button.setBackgroundResource(R.drawable.bg_play_pause_circle)
                } else {
                    entry.button.background = null
                }
            }
            entry.slot == ThemeIds.SLOT_COLLAPSE -> {
                // 规范要求：播放页左上角返回键始终无点击涟漪
                entry.button.background = null
            }
            appliedShell != ButtonShellStyle.NONE -> {
                entry.button.background = null
            }
            borderlessRippleResId != 0 -> {
                entry.button.setBackgroundResource(borderlessRippleResId)
            }
            else -> {
                entry.button.background = null
            }
        }
    }

    private fun restoreClassicIcons() {
        playbackButtonStateRenderer.setCustomIcons(playDrawable = null, pauseDrawable = null)
        for (entry in buttons) {
            if (entry.isPrimaryPlay || entry.slot == ThemeIds.SLOT_LOVE || entry.slot == ThemeIds.SLOT_REPEAT) {
                continue
            }
            entry.button.setImageResource(entry.defaultIconRes)
        }
        applyLoveIconAndTint()
        applyPlayModeIcon()
    }

    private fun loadCustomIcons(
        generation: Int,
        assetRoot: String,
        slotMap: Map<String, String>,
    ) {
        val iconSizePx = (24f * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(24)
        var pendingPlay: Drawable? = null
        var pendingPause: Drawable? = null

        for ((slot, relativePath) in slotMap) {
            val dataModel = resolveIconDataModel(assetRoot, relativePath) ?: continue
            val request = ImageRequest.Builder(context)
                .data(dataModel)
                .size(iconSizePx, iconSizePx)
                .allowHardware(false)
                .target(
                    onSuccess = { drawable ->
                        if (released || generation != applyGeneration) return@target
                        val safeDrawable = drawable.mutate()
                        loadedIcons[slot] = safeDrawable
                        when (slot) {
                            ThemeIds.SLOT_PLAY -> {
                                pendingPlay = safeDrawable
                                playbackButtonStateRenderer.setCustomIcons(pendingPlay, pendingPause)
                            }
                            ThemeIds.SLOT_PAUSE -> {
                                pendingPause = safeDrawable
                                playbackButtonStateRenderer.setCustomIcons(pendingPlay, pendingPause)
                            }
                            ThemeIds.SLOT_LOVE, ThemeIds.SLOT_LOVE_ACTIVE -> applyLoveIconAndTint()
                            ThemeIds.SLOT_REPEAT -> applyPlayModeIcon()
                            else -> {
                                buttons.firstOrNull { it.slot == slot }?.button?.setImageDrawable(safeDrawable)
                            }
                        }
                    },
                )
                .build()
            activeDisposables += svgImageLoader.enqueue(request)
        }
    }

    private fun resolveIconDataModel(assetRoot: String, relativePath: String): Any? {
        val cleanRel = relativePath.trim().trimStart('/')
        if (cleanRel.isEmpty() || cleanRel.contains("..")) return null
        val rootDir = File(assetRoot)
        return if (rootDir.isAbsolute && rootDir.isDirectory) {
            val file = File(rootDir, cleanRel)
            if (file.isFile) file else null
        } else {
            val cleanRoot = assetRoot.trim().trim('/')
            "file:///android_asset/$cleanRoot/$cleanRel"
        }
    }

    private fun applyAllIconTints() {
        val normalTint = ColorStateList.valueOf(currentIconTint)
        for (entry in buttons) {
            when (entry.slot) {
                ThemeIds.SLOT_LOVE -> applyLoveIconAndTint()
                ThemeIds.SLOT_EQ -> applyAudioEffectsTint()
                ThemeIds.SLOT_LISTEN_TOGETHER -> applyListenTogetherTint()
                else -> {
                    entry.button.clearColorFilter()
                    entry.button.imageTintList = normalTint
                }
            }
        }
    }

    private fun applyLoveIconAndTint() {
        val customIcon = if (isLoved) loadedIcons[ThemeIds.SLOT_LOVE_ACTIVE] else loadedIcons[ThemeIds.SLOT_LOVE]
        if (customIcon != null) {
            binding.loveButton.setImageDrawable(customIcon)
        } else {
            binding.loveButton.setImageResource(if (isLoved) R.drawable.ic_love_fill_24 else R.drawable.ic_love_24)
        }
        val color = if (isLoved) {
            ContextCompat.getColor(context, R.color.red)
        } else {
            currentIconTint
        }
        binding.loveButton.clearColorFilter()
        binding.loveButton.imageTintList = ColorStateList.valueOf(color)
    }

    private fun applyAudioEffectsTint() {
        val color = if (isAudioEffectsEnabled) {
            LyricDisplayPrefs.readStyle(context).currentColorArgb
        } else {
            currentIconTint
        }
        binding.audioEffectsButton.clearColorFilter()
        binding.audioEffectsButton.imageTintList = ColorStateList.valueOf(color)
    }

    private fun applyListenTogetherTint() {
        val color = if (isListenTogetherActive) {
            LyricDisplayPrefs.readStyle(context).currentColorArgb
        } else {
            currentIconTint
        }
        binding.listenTogetherButton.clearColorFilter()
        binding.listenTogetherButton.imageTintList = ColorStateList.valueOf(color)
    }

    private fun applyPlayModeIcon() {
        if (currentPlayMode == SettingsPrefs.PlayMode.Order) {
            val customRepeat = loadedIcons[ThemeIds.SLOT_REPEAT]
            if (customRepeat != null) {
                binding.repeatButton.setImageDrawable(customRepeat)
                return
            }
        }
        val iconRes = when (currentPlayMode) {
            SettingsPrefs.PlayMode.Order -> R.drawable.ic_repeat_24
            SettingsPrefs.PlayMode.Shuffle -> R.drawable.ic_shuffle_24
            SettingsPrefs.PlayMode.Single -> R.drawable.ic_repeat_one_24
        }
        binding.repeatButton.setImageResource(iconRes)
    }

    private fun dispatchTapPosition(slot: String, button: ThemePlayerButton) {
        val callback = onButtonTap ?: return
        binding.playerRoot.getLocationInWindow(rootLocation)
        button.getLocationInWindow(buttonLocation)
        val cx = (buttonLocation[0] - rootLocation[0]) + button.width * 0.5f
        val cy = (buttonLocation[1] - rootLocation[1]) + button.height * 0.5f
        callback(slot, cx, cy)
    }

    private fun cancelPendingIconLoads() {
        activeDisposables.forEach { it.dispose() }
        activeDisposables.clear()
    }
}

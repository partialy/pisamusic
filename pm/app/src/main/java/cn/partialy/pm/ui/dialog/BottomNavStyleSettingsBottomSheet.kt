package cn.partialy.pm.ui.dialog

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.view.LayoutInflater
import androidx.activity.ComponentActivity
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.databinding.BottomSheetBottomNavStyleSettingsBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.settings.labelRes
import cn.partialy.pm.ui.widget.MiniPlayerBackdropMode
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import cn.partialy.pm.utils.SettingsPrefs

/**
 * 导航栏设置一体化 BottomSheet：
 * - 所有分段器采用「左侧标题 + 右侧分段器」布局；
 * - 样式（经典/单岛/双岛）动态联动专属配置（封面位置、迷你播放器常驻、打开播放界面）；
 * - 迷你播放器常驻开启时，「打开播放界面」置灰，点击提示无需设置；
 * - 底部「交互设置」管理点击触感、长按触感、拖动触感三项开关。
 */
internal object BottomNavStyleSettingsBottomSheet {

    private const val STYLE_CLASSIC = "classic"
    private const val STYLE_SINGLE = "single"
    private const val STYLE_DUAL = "dual"

    private const val POS_LEFT = "left"
    private const val POS_RIGHT = "right"

    private const val LAND_POS_BOTTOM = "bottom"
    private const val LAND_POS_LEFT = "left"

    private const val OPEN_OFF = "off"
    private const val OPEN_DOUBLE_TAP = "double_tap"
    private const val OPEN_LONG_PRESS = "long_press"

    fun show(
        activity: Activity,
        currentSong: SongInfo? = null,
        onChanged: () -> Unit,
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val dialog = PmBottomSheet.createDialog(activity)
        val binding = BottomSheetBottomNavStyleSettingsBinding.inflate(LayoutInflater.from(activity))

        var currentStyle = SettingsPrefs.getBottomNavStyle(activity)
        val isTabletTopNav = cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics.isTabletTopNavMode(activity)
        var currentLandscapePosition = SettingsPrefs.getLandscapeNavPosition(activity)
        var currentEffect = SettingsPrefs.getBottomNavEffect(activity)
        var currentMiniConfig = SettingsPrefs.getMiniPlayerAppearanceConfig(activity)
        var currentPersistent = SettingsPrefs.isFloatingNavMiniPlayerPersistent(activity)
        var currentOpenMode = SettingsPrefs.getBottomNavCoverOpenPlayerMode(activity)

        fun styleToId(style: SettingsPrefs.BottomNavStyle): String = when (style) {
            SettingsPrefs.BottomNavStyle.Classic -> STYLE_CLASSIC
            SettingsPrefs.BottomNavStyle.SingleIsland -> STYLE_SINGLE
            SettingsPrefs.BottomNavStyle.DualIsland -> STYLE_DUAL
        }

        fun openModeToId(mode: SettingsPrefs.BottomNavCoverOpenPlayerMode): String = when (mode) {
            SettingsPrefs.BottomNavCoverOpenPlayerMode.Off -> OPEN_OFF
            SettingsPrefs.BottomNavCoverOpenPlayerMode.DoubleTap -> OPEN_DOUBLE_TAP
            SettingsPrefs.BottomNavCoverOpenPlayerMode.LongPress -> OPEN_LONG_PRESS
        }

        fun renderOpenPlayerModeState() {
            binding.openPlayerModeSummary.text = when (currentOpenMode) {
                SettingsPrefs.BottomNavCoverOpenPlayerMode.Off ->
                    activity.getString(R.string.settings_appearance_bottom_nav_open_player_off_summary)
                SettingsPrefs.BottomNavCoverOpenPlayerMode.DoubleTap ->
                    activity.getString(R.string.settings_appearance_bottom_nav_open_player_double_tap_summary)
                SettingsPrefs.BottomNavCoverOpenPlayerMode.LongPress ->
                    activity.getString(R.string.settings_appearance_bottom_nav_open_player_long_press_summary)
            }
            binding.openPlayerModeRow.alpha = if (currentPersistent) 0.45f else 1f
            binding.openPlayerModeBlocker.isVisible = currentPersistent
        }

        fun renderLiquidSensorVisibility(animateLayout: Boolean) {
            if (animateLayout) {
                TransitionManager.beginDelayedTransition(
                    binding.styleSheetContent,
                    AutoTransition().apply { duration = 220L },
                )
            }
            val effectSupportsSensor = currentEffect == SettingsPrefs.BottomNavEffect.Frosted ||
                (currentEffect == SettingsPrefs.BottomNavEffect.LiquidGlass &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            val showSensor = (isTabletTopNav ||
                currentStyle.isFloating ||
                currentLandscapePosition == SettingsPrefs.LandscapeNavPosition.Left ||
                currentMiniConfig.backdropMode.isFollowBottomNav) &&
                effectSupportsSensor
            binding.liquidSensorHighlightDivider.isVisible = showSensor
            binding.liquidSensorHighlightRow.isVisible = showSensor
        }

        fun renderMiniPlayerBackdropUi(animateLayout: Boolean) {
            if (animateLayout) {
                TransitionManager.beginDelayedTransition(
                    binding.styleSheetContent,
                    AutoTransition().apply { duration = 220L },
                )
            }
            currentMiniConfig = SettingsPrefs.getMiniPlayerAppearanceConfig(activity)
            val mode = currentMiniConfig.backdropMode
            binding.miniPlayerBackdropSummary.text =
                MiniPlayerAppearanceUiHelper.backdropModeSummary(activity, mode, currentEffect)
            val isWater = mode.isWaterEnabled
            binding.miniPlayerWaterOptionsContainer.isVisible = isWater
            if (isWater) {
                binding.miniPlayerWaterTintSwatch.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(MiniPlayerAppearanceUiHelper.waterTintSwatchColor(currentMiniConfig))
                }
                binding.miniPlayerWaterTintValue.text =
                    MiniPlayerAppearanceUiHelper.waterTintLabel(activity, currentMiniConfig.tintMode)
                val fpsLabel = MiniPlayerAppearanceUiHelper.waterFpsLabel(activity, currentMiniConfig.targetFps)
                binding.miniPlayerWaterAdvancedValue.text = activity.getString(
                    R.string.settings_appearance_mini_player_water_advanced_summary,
                    currentMiniConfig.bubbleCount,
                    fpsLabel,
                )
            }
        }

        fun renderStyleDependentUi(style: SettingsPrefs.BottomNavStyle, animateLayout: Boolean) {
            if (animateLayout) {
                TransitionManager.beginDelayedTransition(
                    binding.styleSheetContent,
                    AutoTransition().apply { duration = 220L },
                )
            }
            if (isTabletTopNav) {
                binding.styleRow.isVisible = false
                binding.styleRowDivider.isVisible = false
                binding.landscapeNavPositionRow.isVisible = false
                binding.landscapeNavPositionDivider.isVisible = false
                binding.immersiveFullscreenRow.isVisible = false
                binding.immersiveFullscreenDivider.isVisible = false
                binding.coverPositionRow.isVisible = false
                binding.coverPositionDivider.isVisible = false
                binding.floatingOptionsContainer.isVisible = false
                renderLiquidSensorVisibility(animateLayout = false)
                return
            }
            val isFloating = style.isFloating
            val isDual = style == SettingsPrefs.BottomNavStyle.DualIsland
            binding.coverPositionRow.isVisible = isDual
            binding.coverPositionDivider.isVisible = isDual
            binding.floatingOptionsContainer.isVisible = isFloating
            renderLiquidSensorVisibility(animateLayout = false)
            renderOpenPlayerModeState()
        }

        // 1. 导航栏样式分段器（经典 / 单岛 / 双岛）
        binding.styleSegment.setStyle(PmSegmentStyle.Standard)
        binding.styleSegment.submitItems(
            value = listOf(
                PmSegmentItem(STYLE_CLASSIC, activity.getString(R.string.settings_appearance_bottom_nav_style_classic)),
                PmSegmentItem(STYLE_SINGLE, activity.getString(R.string.settings_appearance_bottom_nav_style_single)),
                PmSegmentItem(STYLE_DUAL, activity.getString(R.string.settings_appearance_bottom_nav_style_dual)),
            ),
            selectedId = styleToId(currentStyle),
            animate = false,
        )
        binding.styleSegment.onItemSelected = { item ->
            val next = when (item.id) {
                STYLE_SINGLE -> SettingsPrefs.BottomNavStyle.SingleIsland
                STYLE_DUAL -> SettingsPrefs.BottomNavStyle.DualIsland
                else -> SettingsPrefs.BottomNavStyle.Classic
            }
            if (currentStyle != next) {
                currentStyle = next
                SettingsPrefs.setBottomNavStyle(activity, next)
                renderStyleDependentUi(next, animateLayout = true)
                onChanged()
            }
        }

        // 1.5 横屏导航栏位置（底部 / 左侧）
        binding.landscapeNavPositionSegment.setStyle(PmSegmentStyle.Standard)
        binding.landscapeNavPositionSegment.submitItems(
            value = listOf(
                PmSegmentItem(LAND_POS_BOTTOM, activity.getString(R.string.settings_appearance_landscape_nav_position_bottom)),
                PmSegmentItem(LAND_POS_LEFT, activity.getString(R.string.settings_appearance_landscape_nav_position_left)),
            ),
            selectedId = if (currentLandscapePosition == SettingsPrefs.LandscapeNavPosition.Left) LAND_POS_LEFT else LAND_POS_BOTTOM,
            animate = false,
        )
        binding.landscapeNavPositionSegment.onItemSelected = { item ->
            val next = if (item.id == LAND_POS_LEFT) {
                SettingsPrefs.LandscapeNavPosition.Left
            } else {
                SettingsPrefs.LandscapeNavPosition.Bottom
            }
            if (currentLandscapePosition != next) {
                currentLandscapePosition = next
                SettingsPrefs.setLandscapeNavPosition(activity, next)
                renderLiquidSensorVisibility(animateLayout = true)
                onChanged()
            }
        }

        // 1.6 沉浸式全屏（手机横屏隐藏系统状态栏与导航栏）
        binding.immersiveFullscreenSwitch.isChecked =
            SettingsPrefs.isLandscapeImmersiveFullscreenEnabled(activity)
        binding.immersiveFullscreenSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (SettingsPrefs.isLandscapeImmersiveFullscreenEnabled(activity) != isChecked) {
                SettingsPrefs.setLandscapeImmersiveFullscreenEnabled(activity, isChecked)
                (activity as? cn.partialy.pm.activity.base.BaseActivity)?.syncLandscapeImmersiveFullscreen()
                onChanged()
            }
        }
        binding.immersiveFullscreenRow.setOnClickListener {
            binding.immersiveFullscreenSwitch.toggle()
        }

        val effects = SettingsPrefs.BottomNavEffect.entries
        binding.effectSegment.setStyle(PmSegmentStyle.Standard)
        binding.effectSegment.submitItems(
            value = effects.map { PmSegmentItem(it.name, activity.getString(it.labelRes)) },
            selectedId = currentEffect.name,
            animate = false,
        )
        binding.effectSegment.onItemSelected = { item ->
            val nextEffect = effects.first { it.name == item.id }
            currentEffect = nextEffect
            SettingsPrefs.setBottomNavEffect(activity, nextEffect)
            renderMiniPlayerBackdropUi(animateLayout = false)
            renderLiquidSensorVisibility(animateLayout = true)
            onChanged()
        }

        // 迷你播放器底盘分段器（跟随底栏 / 气泡水 / 经典）
        val miniModes = MiniPlayerBackdropMode.entries
        binding.miniPlayerBackdropSegment.setStyle(PmSegmentStyle.Standard)
        binding.miniPlayerBackdropSegment.submitItems(
            value = miniModes.map {
                PmSegmentItem(it.key, MiniPlayerAppearanceUiHelper.backdropModeLabel(activity, it))
            },
            selectedId = currentMiniConfig.backdropMode.key,
            animate = false,
        )
        binding.miniPlayerBackdropSegment.onItemSelected = { item ->
            val nextMode = MiniPlayerBackdropMode.fromKey(item.id)
                ?: MiniPlayerBackdropMode.FOLLOW_BOTTOM_NAV
            if (currentMiniConfig.backdropMode != nextMode) {
                val updated = currentMiniConfig.copy(backdropMode = nextMode)
                currentMiniConfig = updated
                SettingsPrefs.setMiniPlayerAppearanceConfig(activity, updated)
                renderMiniPlayerBackdropUi(animateLayout = true)
                renderLiquidSensorVisibility(animateLayout = false)
                onChanged()
            }
        }
        binding.miniPlayerWaterTintRow.setOnClickListener {
            val host = activity as? ComponentActivity ?: return@setOnClickListener
            MiniPlayerAppearanceUiHelper.showWaterTintPicker(host) {
                renderMiniPlayerBackdropUi(animateLayout = false)
                onChanged()
            }
        }
        binding.miniPlayerWaterAdvancedRow.setOnClickListener {
            val host = activity as? ComponentActivity ?: return@setOnClickListener
            MiniPlayerWaterSettingsBottomSheet.show(
                activity = host,
                currentSong = currentSong,
                onSaved = {
                    renderMiniPlayerBackdropUi(animateLayout = false)
                    onChanged()
                },
            )
        }

        binding.liquidSensorHighlightSwitch.isChecked =
            SettingsPrefs.isBottomNavLiquidSensorHighlightEnabled(activity)
        binding.liquidSensorHighlightSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (SettingsPrefs.isBottomNavLiquidSensorHighlightEnabled(activity) != isChecked) {
                SettingsPrefs.setBottomNavLiquidSensorHighlightEnabled(activity, isChecked)
                onChanged()
            }
        }
        binding.liquidSensorHighlightRow.setOnClickListener {
            binding.liquidSensorHighlightSwitch.toggle()
        }

        // 2. 封面位置分段器（左侧 / 右侧，仅双岛显示）
        binding.coverPositionSegment.setStyle(PmSegmentStyle.Standard)
        val currentPosition = SettingsPrefs.getBottomNavCoverPosition(activity)
        binding.coverPositionSegment.submitItems(
            value = listOf(
                PmSegmentItem(POS_LEFT, activity.getString(R.string.settings_appearance_bottom_nav_cover_left)),
                PmSegmentItem(POS_RIGHT, activity.getString(R.string.settings_appearance_bottom_nav_cover_right)),
            ),
            selectedId = if (currentPosition == SettingsPrefs.BottomNavCoverPosition.Left) POS_LEFT else POS_RIGHT,
            animate = false,
        )
        binding.coverPositionSegment.onItemSelected = { item ->
            val next = if (item.id == POS_LEFT) {
                SettingsPrefs.BottomNavCoverPosition.Left
            } else {
                SettingsPrefs.BottomNavCoverPosition.Right
            }
            if (SettingsPrefs.getBottomNavCoverPosition(activity) != next) {
                SettingsPrefs.setBottomNavCoverPosition(activity, next)
                onChanged()
            }
        }

        // 3. 迷你播放器常驻
        binding.persistentSwitch.isChecked = currentPersistent
        binding.persistentSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (currentPersistent != isChecked) {
                currentPersistent = isChecked
                SettingsPrefs.setFloatingNavMiniPlayerPersistent(activity, isChecked)
                renderOpenPlayerModeState()
                onChanged()
            }
        }
        binding.persistentRow.setOnClickListener {
            binding.persistentSwitch.toggle()
        }

        // 4. 打开播放界面（关闭 / 双击 / 长按；常驻开启时置灰并点击提示）
        binding.openPlayerModeSegment.setStyle(PmSegmentStyle.Standard)
        binding.openPlayerModeSegment.submitItems(
            value = listOf(
                PmSegmentItem(OPEN_OFF, activity.getString(R.string.settings_appearance_bottom_nav_open_player_off)),
                PmSegmentItem(
                    OPEN_DOUBLE_TAP,
                    activity.getString(R.string.settings_appearance_bottom_nav_open_player_double_tap),
                ),
                PmSegmentItem(
                    OPEN_LONG_PRESS,
                    activity.getString(R.string.settings_appearance_bottom_nav_open_player_long_press),
                ),
            ),
            selectedId = openModeToId(currentOpenMode),
            animate = false,
        )
        binding.openPlayerModeSegment.autoSelect = false
        binding.openPlayerModeSegment.onItemSelected = { item ->
            if (currentPersistent) {
                PmMessage.info(activity, R.string.settings_appearance_bottom_nav_open_player_persistent_tip)
            } else {
                val next = when (item.id) {
                    OPEN_OFF -> SettingsPrefs.BottomNavCoverOpenPlayerMode.Off
                    OPEN_DOUBLE_TAP -> SettingsPrefs.BottomNavCoverOpenPlayerMode.DoubleTap
                    else -> SettingsPrefs.BottomNavCoverOpenPlayerMode.LongPress
                }
                binding.openPlayerModeSegment.setSelectedId(item.id, animate = true)
                if (currentOpenMode != next) {
                    currentOpenMode = next
                    SettingsPrefs.setBottomNavCoverOpenPlayerMode(activity, next)
                    renderOpenPlayerModeState()
                    onChanged()
                }
            }
        }
        val showPersistentTip = {
            if (currentPersistent) {
                PmMessage.info(activity, R.string.settings_appearance_bottom_nav_open_player_persistent_tip)
            }
        }
        binding.openPlayerModeRow.setOnClickListener { showPersistentTip() }
        binding.openPlayerModeBlocker.setOnClickListener { showPersistentTip() }

        // 5. 交互设置：点击触感 / 长按触感 / 拖动触感
        binding.tapHapticSwitch.isChecked = SettingsPrefs.isBottomNavTapHapticEnabled(activity)
        binding.tapHapticSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (SettingsPrefs.isBottomNavTapHapticEnabled(activity) != isChecked) {
                SettingsPrefs.setBottomNavTapHapticEnabled(activity, isChecked)
                onChanged()
            }
        }
        binding.tapHapticRow.setOnClickListener { binding.tapHapticSwitch.toggle() }

        binding.longPressHapticSwitch.isChecked = SettingsPrefs.isBottomNavLongPressHapticEnabled(activity)
        binding.longPressHapticSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (SettingsPrefs.isBottomNavLongPressHapticEnabled(activity) != isChecked) {
                SettingsPrefs.setBottomNavLongPressHapticEnabled(activity, isChecked)
                onChanged()
            }
        }
        binding.longPressHapticRow.setOnClickListener { binding.longPressHapticSwitch.toggle() }

        binding.dragHapticSwitch.isChecked = SettingsPrefs.isBottomNavDragHapticEnabled(activity)
        binding.dragHapticSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (SettingsPrefs.isBottomNavDragHapticEnabled(activity) != isChecked) {
                SettingsPrefs.setBottomNavDragHapticEnabled(activity, isChecked)
                onChanged()
            }
        }
        binding.dragHapticRow.setOnClickListener { binding.dragHapticSwitch.toggle() }

        renderMiniPlayerBackdropUi(animateLayout = false)
        renderStyleDependentUi(currentStyle, animateLayout = false)

        dialog.setContentView(binding.root)
        dialog.setOnShowListener {
            PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.80f)
        }
        dialog.setCancelable(true)
        dialog.show()
        PmMessage.register(dialog)
    }
}
